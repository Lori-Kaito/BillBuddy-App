package com.billbuddy.app

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.util.Date

@Database(
    entities = [
        Expense::class,
        Category::class,
        ExpenseGroup::class,
        GroupMember::class,
        ExpenseSplit::class,
        SyncTombstone::class
    ],
    version = 7,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class BillBuddyDatabase : RoomDatabase() {

    abstract fun expenseDao(): ExpenseDao
    abstract fun categoryDao(): CategoryDao
    abstract fun groupDao(): GroupDao
    abstract fun groupMemberDao(): GroupMemberDao
    abstract fun expenseSplitDao(): ExpenseSplitDao
    abstract fun syncTombstoneDao(): SyncTombstoneDao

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

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `clientUuid` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    UPDATE `expenses`
                    SET `clientUuid` = lower(
                        hex(randomblob(4)) || '-' ||
                        hex(randomblob(2)) || '-4' ||
                        substr(hex(randomblob(2)), 2) || '-' ||
                        substr('89ab', abs(random()) % 4 + 1, 1) ||
                        substr(hex(randomblob(2)), 2) || '-' ||
                        hex(randomblob(6))
                    )
                    WHERE `clientUuid` = ''
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_expenses_clientUuid` ON `expenses` (`clientUuid`)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `groupUuid` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    UPDATE `groups`
                    SET `groupUuid` = lower(
                        hex(randomblob(4)) || '-' ||
                        hex(randomblob(2)) || '-4' ||
                        substr(hex(randomblob(2)), 2) || '-' ||
                        substr('89ab', abs(random()) % 4 + 1, 1) ||
                        substr(hex(randomblob(2)), 2) || '-' ||
                        hex(randomblob(6))
                    )
                    WHERE `groupUuid` = ''
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_groups_groupUuid` ON `groups` (`groupUuid`)")

                db.execSQL("ALTER TABLE `group_members` ADD COLUMN `memberUuid` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    UPDATE `group_members`
                    SET `memberUuid` = lower(
                        hex(randomblob(4)) || '-' ||
                        hex(randomblob(2)) || '-4' ||
                        substr(hex(randomblob(2)), 2) || '-' ||
                        substr('89ab', abs(random()) % 4 + 1, 1) ||
                        substr(hex(randomblob(2)), 2) || '-' ||
                        hex(randomblob(6))
                    )
                    WHERE `memberUuid` = ''
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_group_members_memberUuid` ON `group_members` (`memberUuid`)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_tombstones` (
                        `uuid` TEXT NOT NULL,
                        `entityType` TEXT NOT NULL,
                        `deletedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`uuid`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("PRAGMA foreign_keys=OFF")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `group_members_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `groupId` INTEGER NOT NULL,
                        `name` TEXT NOT NULL,
                        `memberUuid` TEXT NOT NULL,
                        `linkedSyncCode` TEXT,
                        FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `group_members_new` (`id`, `groupId`, `name`, `memberUuid`, `linkedSyncCode`)
                    SELECT `id`, `groupId`, `name`, `memberUuid`, NULL
                    FROM `group_members`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `group_members`")
                db.execSQL("ALTER TABLE `group_members_new` RENAME TO `group_members`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_members_groupId` ON `group_members` (`groupId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_group_members_memberUuid` ON `group_members` (`memberUuid`)")
                db.execSQL("PRAGMA foreign_keys=ON")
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
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7
                    )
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