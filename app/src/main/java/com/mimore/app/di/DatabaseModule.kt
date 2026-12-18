package com.mimore.app.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mimore.app.data.db.LibraryDao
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
            .addMigrations(MIGRATION_3_4)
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
}
