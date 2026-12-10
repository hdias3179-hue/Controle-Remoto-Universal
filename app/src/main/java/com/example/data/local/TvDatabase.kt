package com.example.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tv_devices")
data class TvDeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val brandName: String,
    val modelName: String,
    val ipAddress: String,
    val macAddress: String,
    val port: Int,
    val protocolName: String,
    val isPrimary: Boolean,
    val encryptedCredential: String,
    val lastConnectedAt: Long,
)

@Dao
interface TvDeviceDao {
    @Query("SELECT * FROM tv_devices ORDER BY isPrimary DESC, lastConnectedAt DESC, name ASC")
    fun observeAll(): Flow<List<TvDeviceEntity>>

    @Query("SELECT * FROM tv_devices WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TvDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: TvDeviceEntity)

    @Query("UPDATE tv_devices SET name = :newName WHERE id = :id")
    suspend fun rename(id: String, newName: String)

    @Query("UPDATE tv_devices SET encryptedCredential = :encryptedCredential, lastConnectedAt = :timestamp WHERE id = :id")
    suspend fun updateCredential(id: String, encryptedCredential: String, timestamp: Long)

    @Query("UPDATE tv_devices SET lastConnectedAt = :timestamp WHERE id = :id")
    suspend fun updateLastConnected(id: String, timestamp: Long)

    @Query("UPDATE tv_devices SET isPrimary = 0")
    suspend fun clearAllPrimary()

    @Query("UPDATE tv_devices SET isPrimary = 1 WHERE id = :id")
    suspend fun markPrimary(id: String)

    @Transaction
    suspend fun setPrimary(id: String) {
        clearAllPrimary()
        markPrimary(id)
    }

    @Query("DELETE FROM tv_devices WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(entities = [TvDeviceEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun tvDeviceDao(): TvDeviceDao
}
