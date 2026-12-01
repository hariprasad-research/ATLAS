package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.local.entities.AppPreferenceEntity
import com.example.data.local.entities.AttachmentEntity
import com.example.data.local.entities.BackupHistoryEntity
import com.example.data.local.entities.DeviceRegistryEntity
import com.example.data.local.entities.ModelProfileEntity
import com.example.data.local.entities.ToolConnectionEntity
import com.example.data.local.entities.ToolExecutionLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ModelProfileDao {
    @Query("SELECT * FROM model_profiles ORDER BY isPreferred DESC, displayName ASC")
    fun getAllModels(): Flow<List<ModelProfileEntity>>

    @Query("SELECT * FROM model_profiles ORDER BY isPreferred DESC, displayName ASC")
    suspend fun getAllModelsList(): List<ModelProfileEntity>

    @Query("SELECT * FROM model_profiles WHERE id = :id LIMIT 1")
    suspend fun getModelById(id: String): ModelProfileEntity?

    @Query("SELECT * FROM model_profiles WHERE providerType = :providerType")
    suspend fun getModelsByProvider(providerType: String): List<ModelProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: ModelProfileEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(model: ModelProfileEntity)

    @Query("DELETE FROM model_profiles WHERE id = :id")
    suspend fun deleteModel(id: String)
}

@Dao
interface ToolConnectionDao {
    @Query("SELECT * FROM tool_connections ORDER BY updatedAt DESC")
    fun getAllConnections(): Flow<List<ToolConnectionEntity>>

    @Query("SELECT * FROM tool_connections ORDER BY updatedAt DESC")
    suspend fun getAllConnectionsList(): List<ToolConnectionEntity>

    @Query("SELECT * FROM tool_connections WHERE isEnabled = 1 ORDER BY name ASC")
    suspend fun getEnabledConnections(): List<ToolConnectionEntity>

    @Query("SELECT * FROM tool_connections WHERE id = :id LIMIT 1")
    suspend fun getConnectionById(id: String): ToolConnectionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConnection(connection: ToolConnectionEntity)

    @Update
    suspend fun updateConnection(connection: ToolConnectionEntity)

    @Query("DELETE FROM tool_connections WHERE id = :id")
    suspend fun deleteConnection(id: String)

    @Query("DELETE FROM tool_connections")
    suspend fun deleteAll()
}

@Dao
interface ToolExecutionLogDao {
    @Query("SELECT * FROM tool_execution_logs ORDER BY executedAt DESC")
    fun getAllLogs(): Flow<List<ToolExecutionLogEntity>>

    @Query("SELECT * FROM tool_execution_logs ORDER BY executedAt DESC LIMIT :limit")
    suspend fun getRecentLogs(limit: Int = 100): List<ToolExecutionLogEntity>

    @Query("SELECT * FROM tool_execution_logs WHERE connectionId = :connectionId ORDER BY executedAt DESC")
    fun getLogsForConnection(connectionId: String): Flow<List<ToolExecutionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: ToolExecutionLogEntity)

    @Query("DELETE FROM tool_execution_logs")
    suspend fun deleteAll()
}

@Dao
interface DeviceRegistryDao {
    @Query("SELECT * FROM device_registry ORDER BY updatedAt DESC")
    fun getAllDevices(): Flow<List<DeviceRegistryEntity>>

    @Query("SELECT * FROM device_registry ORDER BY updatedAt DESC")
    suspend fun getAllDevicesList(): List<DeviceRegistryEntity>

    @Query("SELECT * FROM device_registry WHERE id = :id LIMIT 1")
    suspend fun getDeviceById(id: String): DeviceRegistryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDevice(device: DeviceRegistryEntity)

    @Query("DELETE FROM device_registry WHERE id = :id")
    suspend fun deleteDevice(id: String)

    @Query("DELETE FROM device_registry")
    suspend fun deleteAll()
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments ORDER BY createdAt DESC")
    fun getAllAttachments(): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments ORDER BY createdAt DESC")
    suspend fun getAllAttachmentsList(): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE ownerType = :ownerType AND ownerId = :ownerId ORDER BY createdAt ASC")
    suspend fun getAttachmentsForOwner(ownerType: String, ownerId: String): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE id = :id LIMIT 1")
    suspend fun getAttachmentById(id: String): AttachmentEntity?

    @Query("UPDATE attachments SET isMissing = :isMissing WHERE id = :id")
    suspend fun updateMissingFlag(id: String, isMissing: Boolean)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAttachment(attachment: AttachmentEntity)

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun deleteAttachment(id: String)

    @Query("DELETE FROM attachments")
    suspend fun deleteAll()
}

@Dao
interface AppPreferenceDao {
    @Query("SELECT * FROM app_preferences ORDER BY prefKey ASC")
    fun getAllPreferences(): Flow<List<AppPreferenceEntity>>

    @Query("SELECT * FROM app_preferences ORDER BY prefKey ASC")
    suspend fun getAllPreferencesList(): List<AppPreferenceEntity>

    @Query("SELECT * FROM app_preferences WHERE isExportable = 1 ORDER BY prefKey ASC")
    suspend fun getExportablePreferences(): List<AppPreferenceEntity>

    @Query("SELECT * FROM app_preferences WHERE prefKey = :key LIMIT 1")
    suspend fun getPreference(key: String): AppPreferenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPreference(pref: AppPreferenceEntity)

    @Query("DELETE FROM app_preferences WHERE prefKey = :key")
    suspend fun deletePreference(key: String)
}

@Dao
interface BackupHistoryDao {
    @Query("SELECT * FROM backup_history ORDER BY timestamp DESC")
    fun getAllHistory(): Flow<List<BackupHistoryEntity>>

    @Query("SELECT * FROM backup_history ORDER BY timestamp DESC")
    suspend fun getAllHistoryList(): List<BackupHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: BackupHistoryEntity)
}
