package com.mimore.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        VipRuleEntity::class,
        TaskLogEntity::class,
        LibraryItemEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class MimoreDatabase : RoomDatabase() {
    abstract fun vipRuleDao(): VipRuleDao
    abstract fun taskLogDao(): TaskLogDao
    abstract fun libraryDao(): LibraryDao
}
