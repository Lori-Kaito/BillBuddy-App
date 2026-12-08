package com.billbuddy.app

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import java.util.UUID

@Entity(
    tableName = "expenses",
    indices = [
        Index(value = ["groupId"]),
        Index(value = ["categoryId"]),
        Index(value = ["clientUuid"], unique = true)
    ]
)
data class Expense(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val amount: Double,
    val categoryId: Long,
    val date: Date,
    val notes: String? = null,
    val receiptImagePath: String? = null,
    val isPersonal: Boolean = true,
    val groupId: Long? = null,
    val paidById: Long? = null,
    val createdAt: Date = Date(),
    val updatedAt: Date = Date(),
    val isLoan: Boolean = false,
    val loanFrequency: String? = null, // "MONTHLY" or "YEARLY"
    val totalInstallments: Int = 0,
    val paidInstallments: Int = 0,
    val nextDueDate: Date? = null,
    val clientUuid: String = UUID.randomUUID().toString()
)

@Entity(tableName = "categories")
data class Category(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val icon: String? = null,
    val color: String? = null,
    val isDefault: Boolean = true
)

@Entity(
    tableName = "groups",
    indices = [Index(value = ["groupUuid"], unique = true)]
)
data class ExpenseGroup(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val description: String? = null,
    val createdAt: Date = Date(),
    val updatedAt: Date = Date(),
    val groupUuid: String = UUID.randomUUID().toString()
)

@Entity(
    tableName = "group_members",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseGroup::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["groupId"]),
        Index(value = ["memberUuid"], unique = true)
    ]
)
data class GroupMember(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val groupId: Long,
    val name: String,
    val memberUuid: String = java.util.UUID.randomUUID().toString(),
    val linkedSyncCode: String? = null
)

@Entity(
    tableName = "expense_splits",
    foreignKeys = [
        ForeignKey(
            entity = Expense::class,
            parentColumns = ["id"],
            childColumns = ["expenseId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GroupMember::class,
            parentColumns = ["id"],
            childColumns = ["memberId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["expenseId"]),
        Index(value = ["memberId"])
    ]
)
data class ExpenseSplit(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val expenseId: Long,
    val memberId: Long,
    val amount: Double,
    val isPaid: Boolean = false,
    val paidAt: Date? = null
)

@Entity(tableName = "sync_tombstones")
data class SyncTombstone(
    @PrimaryKey
    val uuid: String,
    val entityType: String,
    val deletedAt: Date = Date()
)