package com.billbuddy.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.map
import androidx.lifecycle.switchMap
import androidx.lifecycle.viewModelScope
import com.billbuddy.app.network.AutoSyncController
import kotlinx.coroutines.launch
import java.util.*

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val database = BillBuddyDatabase.getDatabase(application)
    private val expenseDao = database.expenseDao()
    private val groupDao = database.groupDao()

    val personalTotal: LiveData<Double?> = expenseDao.getTotalPersonalExpenses()
    val groupBalance: LiveData<Double?> = expenseDao.getTotalGroupSpending()
    val activeLoansCount: LiveData<Int> = expenseDao.getActiveLoansCount()
    val remainingLoansBalance: LiveData<Double?> = expenseDao.getRemainingLoansBalance()
    val totalActiveLoansCommitment: LiveData<Double?> = expenseDao.getTotalActiveLoansCommitment()

    private val _hasGroups = MutableLiveData<Boolean>()
    val hasGroups: LiveData<Boolean> = _hasGroups

    init {
        checkGroups()
    }

    private fun checkGroups() {
        groupDao.getAllGroups().observeForever { groups ->
            _hasGroups.value = groups.isNotEmpty()
        }
    }
}

class AddExpenseViewModel(application: Application) : AndroidViewModel(application) {
    private val database = BillBuddyDatabase.getDatabase(application)
    private val expenseDao = database.expenseDao()
    private val categoryDao = database.categoryDao()

    val categories: LiveData<List<Category>> = categoryDao.getAllCategories()

    fun saveExpense(expense: Expense, onSaved: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = expenseDao.insert(expense)
            AutoSyncController.triggerDebouncedSync()
            onSaved(id)
        }
    }
}

class GroupsViewModel(application: Application) : AndroidViewModel(application) {
    private val database = BillBuddyDatabase.getDatabase(application)
    private val groupDao = database.groupDao()
    private val groupMemberDao = database.groupMemberDao()
    private val expenseDao = database.expenseDao()
    private val categoryDao = database.categoryDao()

    private val _groupsWithCalculations = MutableLiveData<List<GroupWithDetails>>()
    val groupsWithCalculations: LiveData<List<GroupWithDetails>> = _groupsWithCalculations

    val categories = categoryDao.getAllCategories()

    private val groupsObserver = Observer<List<ExpenseGroup>> {
        recalculateGroupDetails()
    }

    private val membersObserver = Observer<List<GroupMember>> {
        recalculateGroupDetails()
    }

    private val expensesObserver = Observer<List<Expense>> {
        recalculateGroupDetails()
    }

    init {
        groupDao.getGroupsWithDetails().observeForever(groupsObserver)
        database.groupMemberDao().getAllGroupMembers().observeForever(membersObserver)
        database.expenseDao().getAllGroupExpenses().observeForever(expensesObserver)
    }

    private fun recalculateGroupDetails() {
        viewModelScope.launch {
            try {
                val allGroups = groupDao.getAllGroupsSync()
                val updatedGroups = allGroups.map { group ->
                    val memberCount = groupDao.getMemberCount(group.id)
                    val totalExpenses = groupDao.getTotalExpenses(group.id)

                    GroupWithDetails(
                        id = group.id,
                        name = group.name,
                        description = group.description,
                        createdAt = group.createdAt,
                        updatedAt = group.updatedAt,
                        memberCount = memberCount,
                        totalExpenses = totalExpenses
                    )
                }
                _groupsWithCalculations.postValue(updatedGroups)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun updateGroup(group: ExpenseGroup) {
        viewModelScope.launch {
            groupDao.update(group)
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun deleteGroup(group: ExpenseGroup) {
        viewModelScope.launch {
            groupMemberDao.deleteAllGroupMembers(group.id)
            deleteGroupExpenses(group.id)
            groupDao.delete(group)
            AutoSyncController.triggerDebouncedSync()
        }
    }

    private suspend fun deleteGroupExpenses(groupId: Long) {
        val expenses = expenseDao.getGroupExpensesSync(groupId)
        expenses.forEach { expense ->
            expenseDao.delete(expense)
        }
    }

    override fun onCleared() {
        super.onCleared()
        groupDao.getGroupsWithDetails().removeObserver(groupsObserver)
        database.groupMemberDao().getAllGroupMembers().removeObserver(membersObserver)
        database.expenseDao().getAllGroupExpenses().removeObserver(expensesObserver)
    }
}

class GroupDetailViewModel(
    application: Application,
    private val groupId: Long
) : AndroidViewModel(application) {

    private val database = BillBuddyDatabase.getDatabase(application)
    private val groupDao = database.groupDao()
    private val groupMemberDao = database.groupMemberDao()
    private val expenseDao = database.expenseDao()
    private val expenseSplitDao = database.expenseSplitDao()

    val groupMembers = groupMemberDao.getGroupMembers(groupId)
    val groupExpenses = expenseDao.getGroupExpenses(groupId)
    val categories = database.categoryDao().getAllCategories()
    val groupTotalPaid: LiveData<Double> = expenseSplitDao.getGroupTotalPaidAmount(groupId)

    val completedExpenseIds: LiveData<List<Long>> = expenseSplitDao.getCompletedExpenseIds(groupId)

    private val _selectedExpenseId = MutableLiveData<Long?>(null)
    val selectedExpenseId: LiveData<Long?> = _selectedExpenseId

    // Automatically tracks balances for whichever single expense is focused
    val memberBalances: LiveData<List<MemberBalance>> = _selectedExpenseId.switchMap { expenseId ->
        if (expenseId != null) {
            expenseSplitDao.getMemberBalancesForExpense(groupId, expenseId)
        } else {
            MutableLiveData(emptyList())
        }
    }

    private val _group = MutableLiveData<ExpenseGroup>()
    val group: LiveData<ExpenseGroup> = _group

    private var knownExpenseIds: Set<Long> = emptySet()

    private val expensesObserver = Observer<List<Expense>> { expenses ->
        val currentIds = expenses.map { it.id }.toSet()
        val newlyAddedExpense = expenses.firstOrNull { it.id !in knownExpenseIds }
        knownExpenseIds = currentIds

        val currentSelected = _selectedExpenseId.value
        _selectedExpenseId.value = when {
            expenses.isEmpty() -> null
            newlyAddedExpense != null -> newlyAddedExpense.id
            currentSelected != null && currentIds.contains(currentSelected) -> currentSelected
            else -> expenses.first().id
        }
    }

    init {
        loadGroup()
        groupExpenses.observeForever(expensesObserver)
    }

    private fun loadGroup() {
        viewModelScope.launch {
            _group.value = groupDao.getGroupById(groupId)
        }
    }

    fun selectExpense(expenseId: Long) {
        if (_selectedExpenseId.value != expenseId) {
            _selectedExpenseId.value = expenseId
        }
    }

    fun markMemberAsSettled(memberId: Long) {
        val focusedExpenseId = _selectedExpenseId.value ?: return
        viewModelScope.launch {
            expenseSplitDao.markMemberSplitAsPaidForExpense(focusedExpenseId, memberId, true, Date())
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun markMemberAsUnsettled(memberId: Long) {
        val focusedExpenseId = _selectedExpenseId.value ?: return
        viewModelScope.launch {
            expenseSplitDao.markMemberSplitAsPaidForExpense(focusedExpenseId, memberId, false, null)
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun updateMember(member: GroupMember) {
        viewModelScope.launch {
            groupMemberDao.update(member)
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun removeMember(member: GroupMember) {
        viewModelScope.launch {
            groupMemberDao.delete(member)
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun deleteGroupExpense(expense: Expense) {
        viewModelScope.launch {
            val splits = expenseSplitDao.getExpenseSplitsSync(expense.id)
            splits.forEach { split ->
                expenseSplitDao.delete(split)
            }
            expenseDao.delete(expense)
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun addMemberAndRecalculateExpenses(newMember: GroupMember) {
        viewModelScope.launch {
            try {
                val newMemberId = groupMemberDao.insert(newMember)
                val groupExpenses = expenseDao.getGroupExpensesSync(groupId)
                val allMembers = groupMemberDao.getGroupMembersSync(groupId)
                val memberCount = allMembers.size

                groupExpenses.forEach { expense ->
                    recalculateExpenseSplits(expense, memberCount, newMemberId)
                }
                AutoSyncController.triggerDebouncedSync()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeMemberAndRecalculateExpenses(memberToRemove: GroupMember) {
        viewModelScope.launch {
            try {
                val groupExpenses = expenseDao.getGroupExpensesSync(groupId)
                deleteAllMemberSplits(memberToRemove.id)
                groupMemberDao.delete(memberToRemove)

                val remainingMembers = groupMemberDao.getGroupMembersSync(groupId)
                val newMemberCount = remainingMembers.size

                if (newMemberCount > 0) {
                    groupExpenses.forEach { expense ->
                        recalculateExpenseAfterRemoval(expense, newMemberCount)
                    }
                }
                AutoSyncController.triggerDebouncedSync()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private suspend fun deleteAllMemberSplits(memberId: Long) {
        val memberSplits = expenseSplitDao.getAllSplitsForMember(memberId)
        memberSplits.forEach { split ->
            expenseSplitDao.delete(split)
        }
    }

    private suspend fun recalculateExpenseAfterRemoval(expense: Expense, newMemberCount: Int) {
        try {
            val remainingSplits = expenseSplitDao.getExpenseSplitsSync(expense.id)
            val newSplitAmount = expense.amount / newMemberCount

            remainingSplits.forEach { split ->
                val updatedSplit = split.copy(amount = newSplitAmount)
                expenseSplitDao.update(updatedSplit)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private suspend fun recalculateExpenseSplits(expense: Expense, newMemberCount: Int, newMemberId: Long) {
        try {
            val existingSplits = expenseSplitDao.getExpenseSplitsSync(expense.id)
            val newSplitAmount = expense.amount / newMemberCount

            existingSplits.forEach { split ->
                val updatedSplit = split.copy(amount = newSplitAmount)
                expenseSplitDao.update(updatedSplit)
            }

            val newSplit = ExpenseSplit(
                expenseId = expense.id,
                memberId = newMemberId,
                amount = newSplitAmount,
                isPaid = false
            )
            expenseSplitDao.insert(newSplit)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onCleared() {
        super.onCleared()
        groupExpenses.removeObserver(expensesObserver)
    }
}

class PersonalHistoryViewModel(application: Application) : AndroidViewModel(application) {
    private val database = BillBuddyDatabase.getDatabase(application)
    private val expenseDao = database.expenseDao()
    private val categoryDao = database.categoryDao()

    val personalExpenses = expenseDao.getPersonalExpensesWithDetails()
    val categories: LiveData<List<Category>> = categoryDao.getAllCategories()

    fun updatePersonalExpense(
        expense: ExpenseWithDetails,
        newTitle: String,
        newAmount: Double,
        newCategoryId: Long,
        newDate: Date,
        newNotes: String?
    ) {
        viewModelScope.launch {
            expenseDao.updatePersonalExpenseDetails(
                expenseId = expense.id,
                title = newTitle,
                amount = newAmount,
                categoryId = newCategoryId,
                date = newDate,
                notes = newNotes?.trim()?.takeIf { it.isNotEmpty() },
                updatedAt = Date()
            )
            AutoSyncController.triggerDebouncedSync()
        }
    }


    fun deleteExpense(expense: Expense) {
        viewModelScope.launch {
            if (expense.isLoan) {
                LoanScheduler.cancelLoanReminder(getApplication<Application>(), expense.id)
            }
            expenseDao.delete(expense)
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun markNextInstallmentPaid(expense: ExpenseWithDetails) {
        if (!expense.isLoan || expense.paidInstallments >= expense.totalInstallments) return

        viewModelScope.launch {
            val appContext = getApplication<Application>()
            val newPaid = expense.paidInstallments + 1
            val nextDue = LoanScheduler.calculateNextDueDate(
                startDate = expense.date,
                frequency = expense.loanFrequency,
                paidInstallments = newPaid,
                totalInstallments = expense.totalInstallments
            )

            expenseDao.updateLoanProgress(
                expenseId = expense.id,
                paidInstallments = newPaid,
                nextDueDate = nextDue
            )

            if (newPaid >= expense.totalInstallments) {
                LoanScheduler.cancelLoanReminder(appContext, expense.id)
            } else {
                val updatedExpense = Expense(
                    id = expense.id,
                    title = expense.title,
                    amount = expense.amount,
                    categoryId = expense.categoryId,
                    date = expense.date,
                    notes = expense.notes,
                    receiptImagePath = expense.receiptImagePath,
                    isPersonal = expense.isPersonal,
                    groupId = expense.groupId,
                    paidById = expense.paidById,
                    createdAt = expense.createdAt,
                    updatedAt = Date(),
                    isLoan = expense.isLoan,
                    loanFrequency = expense.loanFrequency,
                    totalInstallments = expense.totalInstallments,
                    paidInstallments = newPaid,
                    nextDueDate = nextDue
                )
                LoanScheduler.scheduleLoanReminder(appContext, updatedExpense)
            }
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun updateLoanDetails(
        expense: ExpenseWithDetails,
        newTitle: String,
        newAmount: Double,
        newFrequency: String,
        newTotalInstallments: Int,
        newPaidInstallments: Int,
        newCategoryId: Long = expense.categoryId,
        newDate: Date = expense.date,
        newNotes: String? = expense.notes
    ) {
        viewModelScope.launch {
            val appContext = getApplication<Application>()
            val cleanedNotes = newNotes?.trim()?.takeIf { it.isNotEmpty() }
            val clampedPaid = newPaidInstallments.coerceIn(0, newTotalInstallments)
            val nextDue = LoanScheduler.calculateNextDueDate(
                startDate = newDate,
                frequency = newFrequency,
                paidInstallments = clampedPaid,
                totalInstallments = newTotalInstallments
            )

            expenseDao.updateFullLoanDetails(
                expenseId = expense.id,
                title = newTitle,
                amount = newAmount,
                categoryId = newCategoryId,
                date = newDate,
                notes = cleanedNotes,
                loanFrequency = newFrequency,
                totalInstallments = newTotalInstallments,
                paidInstallments = clampedPaid,
                nextDueDate = nextDue,
                updatedAt = Date()
            )

            if (clampedPaid >= newTotalInstallments) {
                LoanScheduler.cancelLoanReminder(appContext, expense.id)
            } else {
                val updatedExpense = Expense(
                    id = expense.id,
                    title = newTitle,
                    amount = newAmount,
                    categoryId = newCategoryId,
                    date = newDate,
                    notes = cleanedNotes,
                    receiptImagePath = expense.receiptImagePath,
                    isPersonal = expense.isPersonal,
                    groupId = expense.groupId,
                    paidById = expense.paidById,
                    createdAt = expense.createdAt,
                    updatedAt = Date(),
                    isLoan = true,
                    loanFrequency = newFrequency,
                    totalInstallments = newTotalInstallments,
                    paidInstallments = clampedPaid,
                    nextDueDate = nextDue
                )
                LoanScheduler.scheduleLoanReminder(appContext, updatedExpense)
            }
            AutoSyncController.triggerDebouncedSync()
        }
    }
}

data class CategoryBreakdownItem(
    val categoryName: String,
    val totalAmount: Double,
    val percentage: Int
)

class SpendingSummaryViewModel(application: Application) : AndroidViewModel(application) {
    private val database = BillBuddyDatabase.getDatabase(application)
    private val expenseDao = database.expenseDao()

    private val _selectedPeriod = MutableLiveData(Period.WEEK)
    val selectedPeriod: LiveData<Period> = _selectedPeriod

    private val _selectedYear = MutableLiveData<String>()
    val selectedYear: LiveData<String> = _selectedYear

    private val _availableYears = MutableLiveData<List<String>>()
    val availableYears: LiveData<List<String>> = _availableYears

    private val filterTrigger = MediatorLiveData<Pair<Period, String>>().apply {
        fun update() {
            val period = _selectedPeriod.value ?: Period.WEEK
            val year = _selectedYear.value ?: getCurrentYear()
            value = Pair(period, year)
        }
        addSource(_selectedPeriod) { update() }
        addSource(_selectedYear) { update() }
    }

    private fun ExpenseWithDetails.effectiveAmount(): Double {
        return if (isLoan && totalInstallments > 0) amount * totalInstallments else amount
    }

    val personalExpenses: LiveData<List<ExpenseWithDetails>> = filterTrigger.switchMap { (period, year) ->
        val (startDate, endDate) = getDateRange(period, year)
        expenseDao.getPersonalExpensesWithDetailsByYearAndPeriod(year, startDate, endDate)
    }

    val totalExpense: LiveData<Double> = personalExpenses.map { expenses ->
        expenses.sumOf { it.effectiveAmount() }
    }

    val categoryBreakdown: LiveData<List<CategoryBreakdownItem>> = personalExpenses.map { expenses ->
        val grandTotal = expenses.sumOf { it.effectiveAmount() }
        if (grandTotal <= 0.0) {
            emptyList()
        } else {
            expenses
                .groupBy { it.categoryName.ifBlank { "Others" } }
                .map { (categoryName, items) ->
                    val catTotal = items.sumOf { it.effectiveAmount() }
                    val pct = ((catTotal / grandTotal) * 100).toInt().coerceIn(1, 100)
                    CategoryBreakdownItem(
                        categoryName = categoryName,
                        totalAmount = catTotal,
                        percentage = pct
                    )
                }
                .sortedByDescending { it.totalAmount }
        }
    }

    init {
        val currentYear = getCurrentYear()
        _selectedYear.value = currentYear
        loadAvailableYears()
    }

    private fun loadAvailableYears() {
        viewModelScope.launch {
            val currentYear = getCurrentYear()
            val dbYears = expenseDao.getAvailableYears().filterNotNull()
            val years = if (dbYears.isEmpty()) listOf(currentYear) else dbYears
            _availableYears.postValue(years)

            val selected = _selectedYear.value
            if (years.isNotEmpty() && !years.contains(selected)) {
                _selectedYear.postValue(years.first())
            }
        }
    }

    fun selectPeriod(period: Period) {
        if (_selectedPeriod.value != period) {
            _selectedPeriod.value = period
        }
    }

    fun selectYear(year: String) {
        if (_selectedYear.value != year) {
            _selectedYear.value = year
        }
    }

    private fun getDateRange(period: Period, year: String): Pair<Date, Date> {
        val yearInt = year.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.YEAR, yearInt)

        return when (period) {
            Period.WEEK -> getCurrentWeekSundayToSaturday()
            Period.MONTH -> {
                val currentYear = Calendar.getInstance().get(Calendar.YEAR)
                if (yearInt == currentYear) {
                    val endCal = Calendar.getInstance()
                    val startCal = Calendar.getInstance()
                    startCal.add(Calendar.MONTH, -1)
                    Pair(startCal.time, endCal.time)
                } else {
                    calendar.set(Calendar.MONTH, Calendar.DECEMBER)
                    calendar.set(Calendar.DAY_OF_MONTH, calendar.getActualMaximum(Calendar.DAY_OF_MONTH))
                    val endDate = calendar.time

                    calendar.add(Calendar.MONTH, -1)
                    val startDate = calendar.time
                    Pair(startDate, endDate)
                }
            }
            Period.YEAR -> {
                val startCal = Calendar.getInstance().apply {
                    set(Calendar.YEAR, yearInt)
                    set(Calendar.MONTH, Calendar.JANUARY)
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }

                val endCal = Calendar.getInstance().apply {
                    set(Calendar.YEAR, yearInt)
                    set(Calendar.MONTH, Calendar.DECEMBER)
                    set(Calendar.DAY_OF_MONTH, 31)
                    set(Calendar.HOUR_OF_DAY, 23)
                    set(Calendar.MINUTE, 59)
                    set(Calendar.SECOND, 59)
                    set(Calendar.MILLISECOND, 999)
                }

                Pair(startCal.time, endCal.time)
            }
        }
    }

    private fun getCurrentWeekSundayToSaturday(): Pair<Date, Date> {
        val calendar = Calendar.getInstance()
        calendar.firstDayOfWeek = Calendar.SUNDAY

        calendar.set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val startOfWeek = calendar.time

        calendar.set(Calendar.DAY_OF_WEEK, Calendar.SATURDAY)
        calendar.set(Calendar.HOUR_OF_DAY, 23)
        calendar.set(Calendar.MINUTE, 59)
        calendar.set(Calendar.SECOND, 59)
        calendar.set(Calendar.MILLISECOND, 999)
        val endOfWeek = calendar.time

        return Pair(startOfWeek, endOfWeek)
    }

    private fun getCurrentYear(): String {
        return Calendar.getInstance().get(Calendar.YEAR).toString()
    }

    enum class Period {
        WEEK, MONTH, YEAR
    }
}

class CategoriesViewModel(application: Application) : AndroidViewModel(application) {
    private val database = BillBuddyDatabase.getDatabase(application)
    private val categoryDao = database.categoryDao()
    private val expenseDao = database.expenseDao()

    val categories = categoryDao.getAllCategories()

    private val _categoriesWithStats = MutableLiveData<List<CategoryWithStats>>()
    val categoriesWithStats: LiveData<List<CategoryWithStats>> = _categoriesWithStats

    private val _categoryExpenses = MutableLiveData<List<ExpenseWithDetails>>()
    val categoryExpenses: LiveData<List<ExpenseWithDetails>> = _categoryExpenses

    private var currentCategoryLiveData: LiveData<List<ExpenseWithDetails>>? = null
    private val categoryExpensesObserver = Observer<List<ExpenseWithDetails>> { expenses ->
        _categoryExpenses.value = expenses
    }

    fun loadCategoriesWithStats() {
        viewModelScope.launch {
            val allCategories = categoryDao.getAllCategoriesSync()
            val categoriesWithStats = allCategories.map { category ->
                val expenses = expenseDao.getPersonalExpensesByCategorySync(category.id)
                CategoryWithStats(
                    id = category.id,
                    name = category.name,
                    icon = category.icon,
                    color = category.color,
                    isDefault = category.isDefault,
                    expenseCount = expenses.size,
                    totalAmount = expenses.sumOf {
                        if (it.isLoan && it.totalInstallments > 0) it.amount * it.totalInstallments else it.amount
                    }
                )
            }
            _categoriesWithStats.postValue(categoriesWithStats)
        }
    }

    fun loadExpensesForCategory(categoryId: Long) {
        currentCategoryLiveData?.removeObserver(categoryExpensesObserver)
        val liveData = expenseDao.getPersonalExpensesByCategoryWithDetails(categoryId)
        currentCategoryLiveData = liveData
        liveData.observeForever(categoryExpensesObserver)
    }

    fun deleteExpense(expense: Expense) {
        viewModelScope.launch {
            if (expense.isLoan) {
                LoanScheduler.cancelLoanReminder(getApplication<Application>(), expense.id)
            }
            expenseDao.delete(expense)
            loadCategoriesWithStats()
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun markNextInstallmentPaid(expense: ExpenseWithDetails) {
        if (!expense.isLoan || expense.paidInstallments >= expense.totalInstallments) return

        viewModelScope.launch {
            val appContext = getApplication<Application>()
            val newPaid = expense.paidInstallments + 1
            val nextDue = LoanScheduler.calculateNextDueDate(
                startDate = expense.date,
                frequency = expense.loanFrequency,
                paidInstallments = newPaid,
                totalInstallments = expense.totalInstallments
            )

            expenseDao.updateLoanProgress(
                expenseId = expense.id,
                paidInstallments = newPaid,
                nextDueDate = nextDue
            )

            if (newPaid >= expense.totalInstallments) {
                LoanScheduler.cancelLoanReminder(appContext, expense.id)
            } else {
                val updatedExpense = Expense(
                    id = expense.id,
                    title = expense.title,
                    amount = expense.amount,
                    categoryId = expense.categoryId,
                    date = expense.date,
                    notes = expense.notes,
                    receiptImagePath = expense.receiptImagePath,
                    isPersonal = expense.isPersonal,
                    groupId = expense.groupId,
                    paidById = expense.paidById,
                    createdAt = expense.createdAt,
                    updatedAt = Date(),
                    isLoan = expense.isLoan,
                    loanFrequency = expense.loanFrequency,
                    totalInstallments = expense.totalInstallments,
                    paidInstallments = newPaid,
                    nextDueDate = nextDue
                )
                LoanScheduler.scheduleLoanReminder(appContext, updatedExpense)
            }
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun updatePersonalExpense(
        expense: ExpenseWithDetails,
        newTitle: String,
        newAmount: Double,
        newCategoryId: Long,
        newDate: Date,
        newNotes: String?
    ) {
        viewModelScope.launch {
            expenseDao.updatePersonalExpenseDetails(
                expenseId = expense.id,
                title = newTitle,
                amount = newAmount,
                categoryId = newCategoryId,
                date = newDate,
                notes = newNotes?.trim()?.takeIf { it.isNotEmpty() },
                updatedAt = Date()
            )
            loadCategoriesWithStats()
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun updateLoanDetails(
        expense: ExpenseWithDetails,
        newTitle: String,
        newAmount: Double,
        newFrequency: String,
        newTotalInstallments: Int,
        newPaidInstallments: Int,
        newCategoryId: Long = expense.categoryId,
        newDate: Date = expense.date,
        newNotes: String? = expense.notes
    ) {
        viewModelScope.launch {
            val appContext = getApplication<Application>()
            val cleanedNotes = newNotes?.trim()?.takeIf { it.isNotEmpty() }
            val clampedPaid = newPaidInstallments.coerceIn(0, newTotalInstallments)
            val nextDue = LoanScheduler.calculateNextDueDate(
                startDate = newDate,
                frequency = newFrequency,
                paidInstallments = clampedPaid,
                totalInstallments = newTotalInstallments
            )

            expenseDao.updateFullLoanDetails(
                expenseId = expense.id,
                title = newTitle,
                amount = newAmount,
                categoryId = newCategoryId,
                date = newDate,
                notes = cleanedNotes,
                loanFrequency = newFrequency,
                totalInstallments = newTotalInstallments,
                paidInstallments = clampedPaid,
                nextDueDate = nextDue,
                updatedAt = Date()
            )

            if (clampedPaid >= newTotalInstallments) {
                LoanScheduler.cancelLoanReminder(appContext, expense.id)
            } else {
                val updatedExpense = Expense(
                    id = expense.id,
                    title = newTitle,
                    amount = newAmount,
                    categoryId = newCategoryId,
                    date = newDate,
                    notes = cleanedNotes,
                    receiptImagePath = expense.receiptImagePath,
                    isPersonal = expense.isPersonal,
                    groupId = expense.groupId,
                    paidById = expense.paidById,
                    createdAt = expense.createdAt,
                    updatedAt = Date(),
                    isLoan = true,
                    loanFrequency = newFrequency,
                    totalInstallments = newTotalInstallments,
                    paidInstallments = clampedPaid,
                    nextDueDate = nextDue
                )
                LoanScheduler.scheduleLoanReminder(appContext, updatedExpense)
            }
            loadCategoriesWithStats()
            AutoSyncController.triggerDebouncedSync()
        }
    }


    fun addCategory(name: String, icon: String?, color: String?) {
        viewModelScope.launch {
            val category = Category(
                name = name,
                icon = icon,
                color = color,
                isDefault = false
            )
            categoryDao.insert(category)
            loadCategoriesWithStats()
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun updateCategory(category: Category) {
        viewModelScope.launch {
            categoryDao.update(category)
            loadCategoriesWithStats()
            AutoSyncController.triggerDebouncedSync()
        }
    }

    fun deleteCategory(category: Category) {
        if (!category.isDefault) {
            viewModelScope.launch {
                categoryDao.delete(category)
                loadCategoriesWithStats()
                AutoSyncController.triggerDebouncedSync()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        currentCategoryLiveData?.removeObserver(categoryExpensesObserver)
    }
}

data class CategoryWithStats(
    val id: Long,
    val name: String,
    val icon: String?,
    val color: String?,
    val isDefault: Boolean,
    val expenseCount: Int,
    val totalAmount: Double
)

class AddGroupExpenseViewModel(application: Application) : AndroidViewModel(application) {
    private val database = BillBuddyDatabase.getDatabase(application)
    private val groupDao = database.groupDao()
    private val groupMemberDao = database.groupMemberDao()
    private val expenseDao = database.expenseDao()
    private val expenseSplitDao = database.expenseSplitDao()
    private val categoryDao = database.categoryDao()

    val categories: LiveData<List<Category>> = categoryDao.getAllCategories()

    private val _groupCreated = MutableLiveData<Long>()
    val groupCreated: LiveData<Long> = _groupCreated

    private val _groupMembers = MutableLiveData<List<GroupMember>>()
    val groupMembers: LiveData<List<GroupMember>> = _groupMembers

    private var currentMembersLiveData: LiveData<List<GroupMember>>? = null
    private val membersObserver = Observer<List<GroupMember>> { members ->
        _groupMembers.value = members
    }

    fun createGroupWithMembers(groupName: String, description: String?, memberNames: List<String>) {
        viewModelScope.launch {
            val group = ExpenseGroup(
                name = groupName,
                description = description
            )
            val groupId = groupDao.insert(group)

            memberNames.forEach { memberName ->
                val member = GroupMember(
                    groupId = groupId,
                    name = memberName
                )
                groupMemberDao.insert(member)
            }

            AutoSyncController.triggerDebouncedSync()
            _groupCreated.value = groupId
        }
    }

    fun loadGroupMembers(groupId: Long) {
        currentMembersLiveData?.removeObserver(membersObserver)
        val liveData = groupMemberDao.getGroupMembers(groupId)
        currentMembersLiveData = liveData
        liveData.observeForever(membersObserver)
    }

    fun addGroupExpense(
        groupId: Long,
        title: String,
        amount: Double,
        categoryId: Long,
        date: Date = Date(),
        notes: String?,
        receiptPath: String?,
        splitAmong: List<Long>
    ) {
        viewModelScope.launch {
            val expense = Expense(
                title = title,
                amount = amount,
                categoryId = categoryId,
                date = date,
                notes = notes,
                receiptImagePath = receiptPath,
                isPersonal = false,
                groupId = groupId,
                paidById = null
            )

            val expenseId = expenseDao.insert(expense)

            val splitAmount = amount / splitAmong.size
            val splits = splitAmong.map { memberId ->
                ExpenseSplit(
                    expenseId = expenseId,
                    memberId = memberId,
                    amount = splitAmount,
                    isPaid = false
                )
            }

            expenseSplitDao.insertAll(splits)
            AutoSyncController.triggerDebouncedSync()
        }
    }

    override fun onCleared() {
        super.onCleared()
        currentMembersLiveData?.removeObserver(membersObserver)
    }
}