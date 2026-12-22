package com.velocitydm.core.storage.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.velocitydm.core.storage.db.DownloadDao
import com.velocitydm.core.storage.db.VelocityDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    private val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN customSafTreeUri TEXT")
        }
    }

    @Provides
    @Singleton
    fun provideVelocityDatabase(@ApplicationContext context: Context): VelocityDatabase {
        return Room.databaseBuilder(
            context,
            VelocityDatabase::class.java,
            "velocity_dm.db"
        ).addMigrations(MIGRATION_2_3)
            .fallbackToDestructiveMigration()
            .build()
    }

    @Provides
    fun provideDownloadDao(database: VelocityDatabase): DownloadDao = database.downloadDao()
}
