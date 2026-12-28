package com.mimore.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        VipRuleEntity::class,
        TaskLogEntity::class,
        LibraryItemEntity::class,
        MemoryRecordEntity::class,
        LocalUsageEventEntity::class,
        MacroRecordEntity::class,
        ContextStyleProfileEntity::class,
        ContextSandboxMessageEntity::class,
        DeskTabEntity::class,
        DeskBookmarkEntity::class,
        DeskTaskEntity::class,
        DeskThreadEntity::class,
        DeskMessageEntity::class,
    ],
    version = 10,
    exportSchema = false,
)
abstract class MimoreDatabase : RoomDatabase() {
    abstract fun vipRuleDao(): VipRuleDao
    abstract fun taskLogDao(): TaskLogDao
    abstract fun libraryDao(): LibraryDao
    abstract fun memoryDao(): MemoryDao
    abstract fun localUsageEventDao(): LocalUsageEventDao
    abstract fun macroDao(): MacroDao
    abstract fun contextStyleProfileDao(): ContextStyleProfileDao
    abstract fun contextSandboxDao(): ContextSandboxDao
    abstract fun deskTabDao(): DeskTabDao
    abstract fun deskBookmarkDao(): DeskBookmarkDao
    abstract fun deskTaskDao(): DeskTaskDao
    abstract fun deskThreadDao(): DeskThreadDao
    abstract fun deskMessageDao(): DeskMessageDao
}
