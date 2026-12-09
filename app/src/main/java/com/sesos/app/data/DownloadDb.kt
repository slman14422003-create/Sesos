package com.sesos.app.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val title: String,
    val kind: String,
    val url: String?,
    val thumbnail: String?,
    val height: Int,
    val all: Boolean,
    val imageUrl: String?,
    val directUrl: String?,
    val status: String,
    val progress: Float,
    val message: String?,
    val errorType: String,
    val uri: String?,
    val mime: String?,
    val attempt: Int,
    val resumable: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val finishedAt: Long,
    val hidden: Boolean,
    @ColumnInfo(defaultValue = "0") val sizeBytes: Long = 0L,
    @ColumnInfo(defaultValue = "0") val sizeExact: Boolean = false,
    @ColumnInfo(defaultValue = "0") val netPolicy: Int = 0
)

@Dao
interface DownloadDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: DownloadEntity)

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun get(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads")
    suspend fun all(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE status IN ('RUNNING', 'QUEUED', 'PAUSED') OR (status = 'ERROR' AND errorType IN ('INTERRUPTED', 'STARTUP_TIMEOUT', 'SERVICE_START')) ORDER BY createdAt ASC")
    suspend fun recoverable(): List<DownloadEntity>

    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun history(): Flow<List<DownloadEntity>>

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM downloads WHERE status IN ('DONE', 'CANCELED', 'ERROR') AND updatedAt < :before")
    suspend fun pruneOlderThan(before: Long): Int
}

@Database(entities = [DownloadEntity::class], version = 2, exportSchema = false)
abstract class DownloadDb : RoomDatabase() {
    abstract fun dao(): DownloadDao

    companion object {
        @Volatile private var instance: DownloadDb? = null

        /** Adds the size and network-policy columns without dropping the saved queue and history. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN sizeBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN sizeExact INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE downloads ADD COLUMN netPolicy INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun get(ctx: Context): DownloadDb =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(ctx.applicationContext, DownloadDb::class.java, "sesos_downloads.db")
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}
