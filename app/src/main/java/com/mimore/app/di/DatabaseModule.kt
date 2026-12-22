package com.mimore.app.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mimore.app.data.db.LibraryDao
import com.mimore.app.data.db.LocalUsageEventDao
import com.mimore.app.data.db.MacroDao
import com.mimore.app.data.db.MemoryDao
import com.mimore.app.data.db.MimoreDatabase
import com.mimore.app.data.db.TaskLogDao
import com.mimore.app.data.db.VipRuleDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `memory_records` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `category` TEXT NOT NULL,
                    `scopePackage` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `content` TEXT NOT NULL,
                    `structuredPayloadJson` TEXT NOT NULL,
                    `source` TEXT NOT NULL,
                    `confidence` REAL NOT NULL,
                    `relevanceScore` REAL NOT NULL,
                    `createdAtMs` INTEGER NOT NULL,
                    `lastUsedAtMs` INTEGER NOT NULL,
                    `lastVerifiedAtMs` INTEGER NOT NULL,
                    `expiresAtMs` INTEGER,
                    `usageCount` INTEGER NOT NULL,
                    `failureCount` INTEGER NOT NULL,
                    `userApproved` INTEGER NOT NULL,
                    `approvalStatus` TEXT NOT NULL,
                    `isSensitive` INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }
    }

    val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `local_usage_events` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `clientRequestId` TEXT NOT NULL,
                    `goalPreview` TEXT NOT NULL,
                    `localDate` TEXT NOT NULL,
                    `timezoneId` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `stepsUsed` INTEGER NOT NULL,
                    `maxSteps` INTEGER NOT NULL,
                    `startedAtMs` INTEGER NOT NULL,
                    `finishedAtMs` INTEGER
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_local_usage_events_clientRequestId` ON `local_usage_events` (`clientRequestId`)",
            )
        }
    }

    val MIGRATION_5_6: Migration = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `macro_records` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `intentSignature` TEXT NOT NULL,
                    `appPackage` TEXT NOT NULL,
                    `stepsJson` TEXT NOT NULL,
                    `successCount` INTEGER NOT NULL,
                    `lastUsedAtMs` INTEGER NOT NULL,
                    `createdAtMs` INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_macro_records_intentSignature_appPackage` ON `macro_records` (`intentSignature`, `appPackage`)",
            )
        }
    }

    @Provides
    @Singleton
    fun provideMimoreDatabase(
        @ApplicationContext context: Context,
    ): MimoreDatabase {
        return Room.databaseBuilder(
            context,
            MimoreDatabase::class.java,
            "mimore_database.db",
        )
            .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
            .fallbackToDestructiveMigrationOnDowngrade()
            .build()
    }

    @Provides
    fun provideVipRuleDao(db: MimoreDatabase): VipRuleDao = db.vipRuleDao()

    @Provides
    fun provideTaskLogDao(db: MimoreDatabase): TaskLogDao = db.taskLogDao()

    @Provides
    fun provideLibraryDao(db: MimoreDatabase): LibraryDao = db.libraryDao()

    @Provides
    fun provideMemoryDao(db: MimoreDatabase): MemoryDao = db.memoryDao()

    @Provides
    fun provideLocalUsageEventDao(db: MimoreDatabase): LocalUsageEventDao = db.localUsageEventDao()

    @Provides
    fun provideMacroDao(db: MimoreDatabase): MacroDao = db.macroDao()
}
