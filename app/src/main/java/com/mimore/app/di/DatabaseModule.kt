package com.mimore.app.di

import android.content.Context
import androidx.room.Room
import com.mimore.app.data.db.LibraryDao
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
            .fallbackToDestructiveMigration()
            .build()
    }

    @Provides
    fun provideVipRuleDao(db: MimoreDatabase): VipRuleDao = db.vipRuleDao()

    @Provides
    fun provideTaskLogDao(db: MimoreDatabase): TaskLogDao = db.taskLogDao()

    @Provides
    fun provideLibraryDao(db: MimoreDatabase): LibraryDao = db.libraryDao()
}
