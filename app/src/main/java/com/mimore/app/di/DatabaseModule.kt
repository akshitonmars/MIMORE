package com.mimore.app.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mimore.app.data.db.ContextSandboxDao
import com.mimore.app.data.db.ContextStyleProfileDao
import com.mimore.app.data.db.DeskBookmarkDao
import com.mimore.app.data.db.DeskMessageDao
import com.mimore.app.data.db.DeskTabDao
import com.mimore.app.data.db.DeskTaskDao
import com.mimore.app.data.db.DeskThreadDao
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

    val MIGRATION_6_7: Migration = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Legacy/unowned rows are strictly quarantined under 'local_guest' and never merged into signed-in accounts.
            db.execSQL("ALTER TABLE `task_logs` ADD COLUMN `owner_uid` TEXT NOT NULL DEFAULT 'local_guest'")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_task_logs_owner_uid_timestampMs` ON `task_logs` (`owner_uid`, `timestampMs`)")

            db.execSQL("ALTER TABLE `library_items` ADD COLUMN `owner_uid` TEXT NOT NULL DEFAULT 'local_guest'")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_library_items_owner_uid_createdAtMs` ON `library_items` (`owner_uid`, `createdAtMs`)")

            db.execSQL("ALTER TABLE `memory_records` ADD COLUMN `owner_uid` TEXT NOT NULL DEFAULT 'local_guest'")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_records_owner_uid_category_scopePackage` ON `memory_records` (`owner_uid`, `category`, `scopePackage`)")

            db.execSQL("ALTER TABLE `vip_rules` ADD COLUMN `owner_uid` TEXT NOT NULL DEFAULT 'local_guest'")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_vip_rules_owner_uid_createdAtMs` ON `vip_rules` (`owner_uid`, `createdAtMs`)")

            // Rebuild macro_records so uniqueness is scoped per (owner_uid, intentSignature, appPackage).
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `macro_records_new` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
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
                """
                INSERT INTO `macro_records_new` (`id`, `owner_uid`, `intentSignature`, `appPackage`, `stepsJson`, `successCount`, `lastUsedAtMs`, `createdAtMs`)
                SELECT `id`, 'local_guest', `intentSignature`, `appPackage`, `stepsJson`, `successCount`, `lastUsedAtMs`, `createdAtMs` FROM `macro_records`
                """.trimIndent(),
            )
            db.execSQL("DROP TABLE `macro_records`")
            db.execSQL("ALTER TABLE `macro_records_new` RENAME TO `macro_records`")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_macro_records_owner_uid_intentSignature_appPackage` ON `macro_records` (`owner_uid`, `intentSignature`, `appPackage`)",
            )

            // Rebuild local_usage_events so uniqueness is scoped per (owner_uid, clientRequestId).
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `local_usage_events_new` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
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
                """
                INSERT INTO `local_usage_events_new` (`id`, `owner_uid`, `clientRequestId`, `goalPreview`, `localDate`, `timezoneId`, `status`, `stepsUsed`, `maxSteps`, `startedAtMs`, `finishedAtMs`)
                SELECT `id`, 'local_guest', `clientRequestId`, `goalPreview`, `localDate`, `timezoneId`, `status`, `stepsUsed`, `maxSteps`, `startedAtMs`, `finishedAtMs` FROM `local_usage_events`
                """.trimIndent(),
            )
            db.execSQL("DROP TABLE `local_usage_events`")
            db.execSQL("ALTER TABLE `local_usage_events_new` RENAME TO `local_usage_events`")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_local_usage_events_owner_uid_clientRequestId` ON `local_usage_events` (`owner_uid`, `clientRequestId`)",
            )
        }
    }

    val MIGRATION_7_8: Migration = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `context_style_profiles` (
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
                    `profileId` TEXT NOT NULL,
                    `name` TEXT NOT NULL,
                    `relationshipTone` TEXT NOT NULL,
                    `isDefault` INTEGER NOT NULL,
                    `profileJson` TEXT NOT NULL,
                    `samplesJson` TEXT NOT NULL,
                    `updatedAtMs` INTEGER NOT NULL,
                    PRIMARY KEY(`owner_uid`, `profileId`)
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_context_style_profiles_owner_uid_isDefault_updatedAtMs` ON `context_style_profiles` (`owner_uid`, `isDefault`, `updatedAtMs`)",
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `context_sandbox_messages` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
                    `speaker` TEXT NOT NULL,
                    `text` TEXT NOT NULL,
                    `safetyFlag` TEXT,
                    `reason` TEXT,
                    `createdAtMs` INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_context_sandbox_messages_owner_uid_createdAtMs` ON `context_sandbox_messages` (`owner_uid`, `createdAtMs`)",
            )
        }
    }

    val MIGRATION_8_9: Migration = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `desk_tabs` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
                    `url` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `lastVisitedAt` INTEGER NOT NULL,
                    `isPinned` INTEGER NOT NULL,
                    `orderIndex` INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_desk_tabs_owner_uid_orderIndex` ON `desk_tabs` (`owner_uid`, `orderIndex`)",
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `desk_bookmarks` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
                    `url` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_desk_bookmarks_owner_uid_url` ON `desk_bookmarks` (`owner_uid`, `url`)",
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `desk_tasks` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
                    `type` TEXT NOT NULL,
                    `goal` TEXT NOT NULL,
                    `targetUrl` TEXT NOT NULL,
                    `condition` TEXT NOT NULL,
                    `intervalMinutes` INTEGER NOT NULL,
                    `status` TEXT NOT NULL,
                    `statusLine` TEXT NOT NULL,
                    `pauseReason` TEXT,
                    `lastSnapshotHash` TEXT NOT NULL,
                    `lastExcerpt` TEXT NOT NULL,
                    `lastCheckedAt` INTEGER NOT NULL,
                    `resultTitle` TEXT NOT NULL,
                    `resultSummary` TEXT NOT NULL,
                    `resultHighlightsJson` TEXT NOT NULL,
                    `resultSourcesJson` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_desk_tasks_owner_uid_status_updatedAt` ON `desk_tasks` (`owner_uid`, `status`, `updatedAt`)",
            )
        }
    }

    val MIGRATION_9_10: Migration = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `desk_threads` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
                    `title` TEXT NOT NULL,
                    `summary` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `stepCount` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_desk_threads_owner_uid_updatedAt` ON `desk_threads` (`owner_uid`, `updatedAt`)",
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `desk_messages` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `owner_uid` TEXT NOT NULL DEFAULT 'local_guest',
                    `threadId` INTEGER NOT NULL,
                    `role` TEXT NOT NULL,
                    `content` TEXT NOT NULL,
                    `stepsJson` TEXT NOT NULL,
                    `sourcesJson` TEXT NOT NULL,
                    `activeTabId` INTEGER,
                    `isRunning` INTEGER NOT NULL,
                    `statusLine` TEXT NOT NULL,
                    `pauseReason` TEXT,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_desk_messages_owner_uid_threadId_createdAt` ON `desk_messages` (`owner_uid`, `threadId`, `createdAt`)",
            )
        }
    }

    val MIGRATION_10_11: Migration = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `desk_threads` ADD COLUMN `tabsJson` TEXT NOT NULL DEFAULT '[]'")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `lastFrameBase64` TEXT")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `lastFrameUrl` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `lastFrameTitle` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `handoffUrl` TEXT")
        }
    }

    val MIGRATION_11_12: Migration = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `desk_threads` ADD COLUMN `turnsCount` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `desk_threads` ADD COLUMN `lastMode` TEXT NOT NULL DEFAULT 'quick'")
            db.execSQL("ALTER TABLE `desk_threads` ADD COLUMN `totalSourcesCount` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `taskMode` TEXT NOT NULL DEFAULT 'quick'")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `followUpsJson` TEXT NOT NULL DEFAULT '[]'")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `elapsedMs` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `sourcesCount` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `livePagesCount` INTEGER NOT NULL DEFAULT 0")
        }
    }

    val MIGRATION_12_13: Migration = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `desk_messages` ADD COLUMN `attachedImagesJson` TEXT NOT NULL DEFAULT '[]'")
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
            .addMigrations(
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
            )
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

    @Provides
    fun provideContextStyleProfileDao(db: MimoreDatabase): ContextStyleProfileDao = db.contextStyleProfileDao()

    @Provides
    fun provideContextSandboxDao(db: MimoreDatabase): ContextSandboxDao = db.contextSandboxDao()

    @Provides
    fun provideDeskTabDao(db: MimoreDatabase): DeskTabDao = db.deskTabDao()

    @Provides
    fun provideDeskBookmarkDao(db: MimoreDatabase): DeskBookmarkDao = db.deskBookmarkDao()

    @Provides
    fun provideDeskTaskDao(db: MimoreDatabase): DeskTaskDao = db.deskTaskDao()

    @Provides
    fun provideDeskThreadDao(db: MimoreDatabase): DeskThreadDao = db.deskThreadDao()

    @Provides
    fun provideDeskMessageDao(db: MimoreDatabase): DeskMessageDao = db.deskMessageDao()
}
