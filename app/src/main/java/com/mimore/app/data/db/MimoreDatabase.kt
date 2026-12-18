package com.mimore.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        VipRuleEntity::class,
        TaskLogEntity::class,
        LibraryItemEntity::class,
        MemoryRecordEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class MimoreDatabase : RoomDatabase() {
    abstract fun vipRuleDao(): VipRuleDao
    abstract fun taskLogDao(): TaskLogDao
    abstract fun libraryDao(): LibraryDao
    abstract fun memoryDao(): MemoryDao
}
