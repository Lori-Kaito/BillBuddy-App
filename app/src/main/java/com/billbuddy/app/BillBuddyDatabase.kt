package com.billbuddy.app

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import android.content.Context
import java.util.Date

@Database(
    entities = [
        Expense::class,
        Category::class,
        ExpenseGroup::class,
        GroupMember::class,
        ExpenseSplit::class
    ],
    version = 3,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class BillBuddyDatabase : RoomDatabase() {

    abstract fun expenseDao(): ExpenseDao
    abstract fun categoryDao(): CategoryDao
    abstract fun groupDao(): GroupDao
    abstract fun groupMemberDao(): GroupMemberDao
    abstract fun expenseSplitDao(): ExpenseSplitDao

    companion object {
        @Volatile
        private var INSTANCE: BillBuddyDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expenses_groupId` ON `expenses` (`groupId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expenses_categoryId` ON `expenses` (`categoryId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_members_groupId` ON `group_members` (`groupId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_splits_expenseId` ON `expense_splits` (`expenseId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_splits_memberId` ON `expense_splits` (`memberId`)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `isLoan` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `loanFrequency` TEXT")
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `totalInstallments` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `paidInstallments` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `nextDueDate` INTEGER")
            }
        }

        fun getDatabase(context: Context): BillBuddyDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    BillBuddyDatabase::class.java,
                    "billbuddy_database"
                )
                    .addCallback(DatabaseCallback())
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

class Converters {
    @androidx.room.TypeConverter
    fun fromTimestamp(value: Long?): Date? {
        return value?.let { Date(it) }
    }

    @androidx.room.TypeConverter
    fun dateToTimestamp(date: Date?): Long? {
        return date?.time
    }
}

class DatabaseCallback : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        super.onCreate(db)

        val categories = listOf(
            "INSERT INTO categories (name, icon, color, isDefault) VALUES ('Food & Dining', 'restaurant', '#FF6B6B', 1)",
            "INSERT INTO categories (name, icon, color, isDefault) VALUES ('Groceries', 'shopping_cart', '#4ECDC4', 1)",
            "INSERT INTO categories (name, icon, color, isDefault) VALUES ('Transportation', 'directions_car', '#45B7D1', 1)",
            "INSERT INTO categories (name, icon, color, isDefault) VALUES ('Utilities', 'home', '#96CEB4', 1)",
            "INSERT INTO categories (name, icon, color, isDefault) VALUES ('Entertainment', 'movie', '#DDA0DD', 1)",
            "INSERT INTO categories (name, icon, color, isDefault) VALUES ('Healthcare', 'local_hospital', '#FFB6C1', 1)",
            "INSERT INTO categories (name, icon, color, isDefault) VALUES ('Shopping', 'shopping_bag', '#F4A460', 1)",
            "INSERT INTO categories (name, icon, color, isDefault) VALUES ('Others', 'category', '#D3D3D3', 1)"
        )

        categories.forEach { db.execSQL(it) }
    }
}