package com.billbuddy.app

import androidx.room.*
import androidx.lifecycle.LiveData
import java.util.Date

@Dao
interface ExpenseDao {

    @Insert
    suspend fun insert(expense: Expense): Long

    @Update
    suspend fun update(expense: Expense)

    @Delete
    suspend fun delete(expense: Expense)

    @Query("SELECT * FROM expenses WHERE id = :id")
    suspend fun getExpenseById(id: Long): Expense?

    @Query("SELECT * FROM expenses")
    suspend fun getAllExpensesSync(): List<Expense>

    @Query("SELECT * FROM expenses WHERE clientUuid = :clientUuid LIMIT 1")
    suspend fun getExpenseByClientUuid(clientUuid: String): Expense?

    @Query("DELETE FROM expenses WHERE clientUuid = :clientUuid")
    suspend fun deleteByClientUuid(clientUuid: String)

    @Query("SELECT * FROM expenses WHERE isPersonal = 1 AND isLoan = 1 AND paidInstallments < totalInstallments AND nextDueDate IS NOT NULL")
    suspend fun getActiveLoansSync(): List<Expense>

    @Query("UPDATE expenses SET paidInstallments = :paidInstallments, nextDueDate = :nextDueDate, updatedAt = :updatedAt WHERE id = :expenseId")
    suspend fun updateLoanProgress(expenseId: Long, paidInstallments: Int, nextDueDate: Date?, updatedAt: Date = Date())

    @Query("""
        UPDATE expenses 
        SET title = :title,
            amount = :amount,
            loanFrequency = :loanFrequency,
            totalInstallments = :totalInstallments,
            paidInstallments = :paidInstallments,
            nextDueDate = :nextDueDate,
            updatedAt = :updatedAt
        WHERE id = :expenseId
    """)
    suspend fun updateLoanDetails(
        expenseId: Long,
        title: String,
        amount: Double,
        loanFrequency: String?,
        totalInstallments: Int,
        paidInstallments: Int,
        nextDueDate: Date?,
        updatedAt: Date = Date()
    )

    @Query("""
        UPDATE expenses
        SET title = :title,
            amount = :amount,
            categoryId = :categoryId,
            date = :date,
            notes = :notes,
            updatedAt = :updatedAt
        WHERE id = :expenseId
    """)
    suspend fun updatePersonalExpenseDetails(
        expenseId: Long,
        title: String,
        amount: Double,
        categoryId: Long,
        date: Date,
        notes: String?,
        updatedAt: Date = Date()
    )

    @Query("""
        UPDATE expenses
        SET title = :title,
            amount = :amount,
            categoryId = :categoryId,
            date = :date,
            notes = :notes,
            loanFrequency = :loanFrequency,
            totalInstallments = :totalInstallments,
            paidInstallments = :paidInstallments,
            nextDueDate = :nextDueDate,
            updatedAt = :updatedAt
        WHERE id = :expenseId
    """)
    suspend fun updateFullLoanDetails(
        expenseId: Long,
        title: String,
        amount: Double,
        categoryId: Long,
        date: Date,
        notes: String?,
        loanFrequency: String?,
        totalInstallments: Int,
        paidInstallments: Int,
        nextDueDate: Date?,
        updatedAt: Date = Date()
    )


    @Query("""
        SELECT * FROM expenses
        WHERE isPersonal = 1 AND isLoan = 1 AND paidInstallments < totalInstallments
        ORDER BY nextDueDate ASC, date DESC
    """)
    fun getActiveLoans(): LiveData<List<Expense>>

    @Query("""
        SELECT COUNT(*) FROM expenses
        WHERE isPersonal = 1 AND isLoan = 1 AND paidInstallments < totalInstallments
    """)
    fun getActiveLoansCount(): LiveData<Int>

    @Query("""
        SELECT SUM((totalInstallments - paidInstallments) * amount) FROM expenses
        WHERE isPersonal = 1 AND isLoan = 1 AND paidInstallments < totalInstallments
    """)
    fun getRemainingLoansBalance(): LiveData<Double?>

    @Query("""
        SELECT SUM(totalInstallments * amount) FROM expenses
        WHERE isPersonal = 1 AND isLoan = 1 AND paidInstallments < totalInstallments
    """)
    fun getTotalActiveLoansCommitment(): LiveData<Double?>

    @Query("SELECT * FROM expenses WHERE isPersonal = 0 ORDER BY date DESC, id DESC")
    fun getAllGroupExpenses(): LiveData<List<Expense>>

    @Query("SELECT * FROM expenses WHERE isPersonal = 1 ORDER BY date DESC")
    fun getAllPersonalExpenses(): LiveData<List<Expense>>

    @Query("SELECT * FROM expenses WHERE groupId = :groupId ORDER BY date DESC, id DESC")
    fun getGroupExpenses(groupId: Long): LiveData<List<Expense>>

    @Query("SELECT * FROM expenses WHERE groupId = :groupId")
    suspend fun getGroupExpensesSync(groupId: Long): List<Expense>

    @Query("""
        SELECT SUM(
            CASE 
                WHEN isLoan = 1 AND totalInstallments > 0 THEN amount * totalInstallments 
                ELSE amount 
            END
        ) FROM expenses WHERE isPersonal = 1
    """)
    fun getTotalPersonalExpenses(): LiveData<Double?>

    @Query("SELECT SUM(amount) FROM expenses WHERE isPersonal = 0")
    fun getTotalGroupSpending(): LiveData<Double?>

    @Query("""
        SELECT SUM(
            CASE 
                WHEN isLoan = 1 AND totalInstallments > 0 THEN amount * totalInstallments 
                ELSE amount 
            END
        ) FROM expenses WHERE isPersonal = 1 AND date BETWEEN :startDate AND :endDate
    """)
    fun getPersonalExpensesBetweenDates(startDate: Date, endDate: Date): LiveData<Double?>

    @Query("""
        SELECT e.*, c.name as categoryName, c.icon as categoryIcon, c.color as categoryColor
        FROM expenses e
        LEFT JOIN categories c ON e.categoryId = c.id
        WHERE e.isPersonal = 1
        ORDER BY e.date DESC
    """)
    fun getPersonalExpensesWithDetails(): LiveData<List<ExpenseWithDetails>>

    @Query("""
        SELECT SUM(
            CASE 
                WHEN e.isLoan = 1 AND e.totalInstallments > 0 THEN e.amount * e.totalInstallments 
                ELSE e.amount 
            END
        ) as total, categoryId, c.name as categoryName, c.color as categoryColor
        FROM expenses e
        LEFT JOIN categories c ON e.categoryId = c.id
        WHERE e.isPersonal = 1 AND e.date BETWEEN :startDate AND :endDate
        GROUP BY categoryId
        ORDER BY total DESC
    """)
    fun getPersonalExpensesByCategoryBetweenDates(
        startDate: Date,
        endDate: Date
    ): LiveData<List<CategoryExpenseSum>>

    @Query("""
    SELECT e.*, c.name as categoryName, c.icon as categoryIcon, c.color as categoryColor
    FROM expenses e
    LEFT JOIN categories c ON e.categoryId = c.id
    WHERE e.isPersonal = 1 AND e.date BETWEEN :startDate AND :endDate
    ORDER BY e.date DESC
""")
    fun getPersonalExpensesWithDetailsBetweenDates(
        startDate: Date,
        endDate: Date
    ): LiveData<List<ExpenseWithDetails>>

    @Query("SELECT * FROM expenses WHERE isPersonal = 1 AND categoryId = :categoryId")
    suspend fun getPersonalExpensesByCategorySync(categoryId: Long): List<Expense>

    @Query("""
    SELECT e.*, c.name as categoryName, c.icon as categoryIcon, c.color as categoryColor
    FROM expenses e
    LEFT JOIN categories c ON e.categoryId = c.id
    WHERE e.isPersonal = 1 AND e.categoryId = :categoryId
    ORDER BY e.date DESC
""")
    fun getPersonalExpensesByCategoryWithDetails(categoryId: Long): LiveData<List<ExpenseWithDetails>>

    @Query("""
        SELECT DISTINCT CAST(strftime('%Y', date/1000, 'unixepoch') AS TEXT) as year 
        FROM expenses 
        WHERE isPersonal = 1 
        AND date IS NOT NULL
        AND strftime('%Y', date/1000, 'unixepoch') IS NOT NULL
        AND strftime('%Y', date/1000, 'unixepoch') != ''
        ORDER BY year DESC
    """)
    suspend fun getAvailableYears(): List<String>

    @Query("""
        SELECT e.*, c.name as categoryName, c.icon as categoryIcon, c.color as categoryColor
        FROM expenses e
        LEFT JOIN categories c ON e.categoryId = c.id
        WHERE e.isPersonal = 1 
        AND strftime('%Y', e.date/1000, 'unixepoch') = :year
        AND e.date BETWEEN :startDate AND :endDate
        ORDER BY e.date DESC
    """)
    fun getPersonalExpensesWithDetailsByYearAndPeriod(
        year: String,
        startDate: Date,
        endDate: Date
    ): LiveData<List<ExpenseWithDetails>>

    @Query("""
        SELECT SUM(
            CASE 
                WHEN isLoan = 1 AND totalInstallments > 0 THEN amount * totalInstallments 
                ELSE amount 
            END
        ) 
        FROM expenses 
        WHERE isPersonal = 1 
        AND strftime('%Y', date/1000, 'unixepoch') = :year
        AND date BETWEEN :startDate AND :endDate
    """)
    fun getPersonalExpensesByYearAndPeriod(
        year: String,
        startDate: Date,
        endDate: Date
    ): LiveData<Double?>

    @Query("""
        SELECT SUM(
            CASE 
                WHEN e.isLoan = 1 AND e.totalInstallments > 0 THEN e.amount * e.totalInstallments 
                ELSE e.amount 
            END
        ) as total, categoryId, c.name as categoryName, c.color as categoryColor
        FROM expenses e
        LEFT JOIN categories c ON e.categoryId = c.id
        WHERE e.isPersonal = 1 
        AND strftime('%Y', e.date/1000, 'unixepoch') = :year
        AND e.date BETWEEN :startDate AND :endDate
        GROUP BY categoryId
        ORDER BY total DESC
    """)
    fun getPersonalExpensesByCategoryByYearAndPeriod(
        year: String,
        startDate: Date,
        endDate: Date
    ): LiveData<List<CategoryExpenseSum>>
}

data class CategoryExpenseSum(
    val total: Double,
    val categoryId: Long,
    val categoryName: String,
    val categoryColor: String
)

@Dao
interface CategoryDao {

    @Insert
    suspend fun insert(category: Category)

    @Update
    suspend fun update(category: Category)

    @Delete
    suspend fun delete(category: Category)

    @Query("SELECT * FROM categories ORDER BY name")
    fun getAllCategories(): LiveData<List<Category>>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getCategoryById(id: Long): Category?

    @Query("SELECT * FROM categories ORDER BY name")
    suspend fun getAllCategoriesSync(): List<Category>
}

@Dao
interface GroupDao {

    @Insert
    suspend fun insert(group: ExpenseGroup): Long

    @Update
    suspend fun update(group: ExpenseGroup)

    @Delete
    suspend fun delete(group: ExpenseGroup)

    @Query("DELETE FROM groups WHERE groupUuid = :groupUuid")
    suspend fun deleteByGroupUuid(groupUuid: String)

    @Query("SELECT * FROM groups ORDER BY createdAt DESC")
    suspend fun getAllGroupsSync(): List<ExpenseGroup>

    @Query("SELECT * FROM groups ORDER BY createdAt DESC")
    fun getAllGroups(): LiveData<List<ExpenseGroup>>

    @Query("SELECT * FROM groups WHERE id = :id")
    suspend fun getGroupById(id: Long): ExpenseGroup?

    @Query("SELECT * FROM groups ORDER BY createdAt DESC")
    fun getGroupsWithDetails(): LiveData<List<ExpenseGroup>>

    @Query("SELECT COUNT(*) FROM group_members WHERE groupId = :groupId")
    suspend fun getMemberCount(groupId: Long): Int

    @Query("SELECT COALESCE(SUM(amount), 0.0) FROM expenses WHERE groupId = :groupId AND isPersonal = 0")
    suspend fun getTotalExpenses(groupId: Long): Double
}

data class GroupWithDetails(
    val id: Long,
    val name: String,
    val description: String?,
    val createdAt: Date,
    val updatedAt: Date,
    val memberCount: Int,
    val totalExpenses: Double
)

@Dao
interface GroupMemberDao {

    @Insert
    suspend fun insert(member: GroupMember): Long

    @Update
    suspend fun update(member: GroupMember)

    @Delete
    suspend fun delete(member: GroupMember)

    @Query("SELECT * FROM group_members ORDER BY groupId, name")
    fun getAllGroupMembers(): LiveData<List<GroupMember>>

    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY name")
    fun getGroupMembers(groupId: Long): LiveData<List<GroupMember>>

    @Query("DELETE FROM group_members WHERE groupId = :groupId")
    suspend fun deleteAllGroupMembers(groupId: Long)

    @Query("SELECT * FROM group_members WHERE groupId = :groupId")
    suspend fun getGroupMembersSync(groupId: Long): List<GroupMember>
}

@Dao
interface ExpenseSplitDao {

    @Insert
    suspend fun insert(split: ExpenseSplit)

    @Insert
    suspend fun insertAll(splits: List<ExpenseSplit>)

    @Update
    suspend fun update(split: ExpenseSplit)

    @Query("DELETE FROM expense_splits WHERE expenseId = :expenseId")
    suspend fun deleteSplitsForExpense(expenseId: Long)

    @Query("UPDATE expense_splits SET isPaid = :isPaid, paidAt = :paidAt WHERE id = :splitId")
    suspend fun updatePaymentStatus(splitId: Long, isPaid: Boolean, paidAt: Date?)

    @Query("SELECT * FROM expense_splits WHERE expenseId = :expenseId")
    suspend fun getExpenseSplitsSync(expenseId: Long): List<ExpenseSplit>

    @Query("SELECT * FROM expense_splits WHERE expenseId = :expenseId")
    fun getExpenseSplits(expenseId: Long): LiveData<List<ExpenseSplit>>

    @Query("""
        SELECT es.*, gm.name as memberName
        FROM expense_splits es
        LEFT JOIN group_members gm ON es.memberId = gm.id
        WHERE es.expenseId = :expenseId
    """)
    fun getExpenseSplitsWithMemberNames(expenseId: Long): LiveData<List<SplitWithMemberName>>

    @Query("""
        SELECT gm.id as memberId, gm.name as memberName,
        COALESCE(SUM(CASE WHEN es.isPaid = 0 THEN es.amount ELSE 0 END), 0) as owedAmount,
        COALESCE(SUM(CASE WHEN es.isPaid = 1 THEN es.amount ELSE 0 END), 0) as paidAmount
        FROM group_members gm
        LEFT JOIN expense_splits es ON gm.id = es.memberId
        WHERE gm.groupId = :groupId
        GROUP BY gm.id
    """)
    fun getGroupMemberBalances(groupId: Long): LiveData<List<MemberBalance>>

    // Balances strictly for a single focused expense
    @Query("""
        SELECT gm.id as memberId, gm.name as memberName,
        COALESCE(SUM(CASE WHEN es.isPaid = 0 THEN es.amount ELSE 0 END), 0) as owedAmount,
        COALESCE(SUM(CASE WHEN es.isPaid = 1 THEN es.amount ELSE 0 END), 0) as paidAmount
        FROM group_members gm
        LEFT JOIN expense_splits es ON gm.id = es.memberId AND es.expenseId = :expenseId
        WHERE gm.groupId = :groupId
        GROUP BY gm.id
    """)
    fun getMemberBalancesForExpense(groupId: Long, expenseId: Long): LiveData<List<MemberBalance>>

    @Query("""
        SELECT COALESCE(SUM(es.amount), 0.0)
        FROM expense_splits es
        INNER JOIN expenses e ON es.expenseId = e.id
        WHERE e.groupId = :groupId AND e.isPersonal = 0 AND es.isPaid = 1
    """)
    fun getGroupTotalPaidAmount(groupId: Long): LiveData<Double>

    @Query("""
        SELECT e.id
        FROM expenses e
        INNER JOIN expense_splits es ON es.expenseId = e.id
        WHERE e.groupId = :groupId AND e.isPersonal = 0
        GROUP BY e.id
        HAVING COUNT(es.id) > 0 AND SUM(CASE WHEN es.isPaid = 0 THEN 1 ELSE 0 END) = 0
    """)
    fun getCompletedExpenseIds(groupId: Long): LiveData<List<Long>>

    // Update payment status strictly for one member on one focused expense
    @Query("UPDATE expense_splits SET isPaid = :isPaid, paidAt = :paidAt WHERE expenseId = :expenseId AND memberId = :memberId")
    suspend fun markMemberSplitAsPaidForExpense(expenseId: Long, memberId: Long, isPaid: Boolean, paidAt: Date?)

    @Query("UPDATE expense_splits SET isPaid = :isPaid, paidAt = :paidAt WHERE memberId = :memberId")
    suspend fun markAllMemberSplitsAsPaid(memberId: Long, isPaid: Boolean, paidAt: Date?)

    @Query("SELECT * FROM expense_splits WHERE memberId = :memberId")
    suspend fun getAllSplitsForMember(memberId: Long): List<ExpenseSplit>

    @Delete
    suspend fun delete(split: ExpenseSplit)
}

data class SplitWithMemberName(
    val id: Long,
    val expenseId: Long,
    val memberId: Long,
    val memberName: String,
    val amount: Double,
    val isPaid: Boolean,
    val paidAt: Date?
)

data class MemberBalance(
    val memberId: Long,
    val memberName: String,
    val owedAmount: Double,
    val paidAmount: Double
)

@Dao
interface SyncTombstoneDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tombstone: SyncTombstone)

    @Query("SELECT * FROM sync_tombstones")
    suspend fun getAllSync(): List<SyncTombstone>

    @Query("DELETE FROM sync_tombstones WHERE uuid IN (:uuids)")
    suspend fun deleteByUuids(uuids: List<String>)
}