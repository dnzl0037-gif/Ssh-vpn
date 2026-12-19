package com.example.storage

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "encrypted_profiles")
data class EncryptedProfileEntity(
    @PrimaryKey val id: String,
    val protocolWireType: String,
    val isLocked: Boolean,
    val isDeviceBound: Boolean,
    val expiresAtUtcEpochMs: Long?,
    val encryptedPayload: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

@Entity(tableName = "session_summaries")
data class SessionSummaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: String,
    val profileDisplayLabel: String,
    val protocolLabel: String,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long?,
    val downloadedBytes: Long,
    val uploadedBytes: Long,
    val peakDownloadBps: Long,
    val peakDownloadTimeEpochMs: Long,
    val peakUploadBps: Long,
    val peakUploadTimeEpochMs: Long,
    val droppedUdpPackets: Long,
    val wasResumed: Boolean
)

@Entity(tableName = "traffic_samples")
data class TrafficSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val timestampEpochMs: Long,
    val downloadBps: Long,
    val uploadBps: Long,
    val isGapMarker: Boolean = false
)

@Dao
interface ProfileDao {
    @Query("SELECT * FROM encrypted_profiles ORDER BY updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<EncryptedProfileEntity>>

    @Query("SELECT * FROM encrypted_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EncryptedProfileEntity?

    @Query("SELECT COUNT(*) FROM encrypted_profiles")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EncryptedProfileEntity)

    @Query("DELETE FROM encrypted_profiles WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM encrypted_profiles")
    suspend fun deleteAll()
}

@Dao
interface StatsDao {
    @Query("SELECT * FROM session_summaries ORDER BY startedAtEpochMs DESC LIMIT 50")
    fun observeSessions(): Flow<List<SessionSummaryEntity>>

    @Query("SELECT * FROM traffic_samples WHERE timestampEpochMs >= :sinceEpochMs ORDER BY timestampEpochMs ASC")
    fun observeSamplesSince(sinceEpochMs: Long): Flow<List<TrafficSampleEntity>>

    @Query("SELECT * FROM traffic_samples WHERE sessionId = :sessionId ORDER BY timestampEpochMs ASC")
    fun observeSamplesForSession(sessionId: Long): Flow<List<TrafficSampleEntity>>

    @Insert
    suspend fun insertSession(session: SessionSummaryEntity): Long

    @Query(
        """
        UPDATE session_summaries
        SET endedAtEpochMs = :endedAtEpochMs,
            downloadedBytes = :downloadedBytes,
            uploadedBytes = :uploadedBytes,
            peakDownloadBps = :peakDownloadBps,
            peakDownloadTimeEpochMs = :peakDownloadTimeEpochMs,
            peakUploadBps = :peakUploadBps,
            peakUploadTimeEpochMs = :peakUploadTimeEpochMs,
            droppedUdpPackets = :droppedUdpPackets
        WHERE id = :sessionId
        """
    )
    suspend fun updateSession(
        sessionId: Long,
        endedAtEpochMs: Long?,
        downloadedBytes: Long,
        uploadedBytes: Long,
        peakDownloadBps: Long,
        peakDownloadTimeEpochMs: Long,
        peakUploadBps: Long,
        peakUploadTimeEpochMs: Long,
        droppedUdpPackets: Long
    )

    @Insert
    suspend fun insertSample(sample: TrafficSampleEntity)

    @Query("DELETE FROM traffic_samples WHERE timestampEpochMs < :cutoffEpochMs")
    suspend fun pruneSamplesBefore(cutoffEpochMs: Long)

    @Query("DELETE FROM session_summaries WHERE startedAtEpochMs < :cutoffEpochMs AND endedAtEpochMs IS NOT NULL")
    suspend fun pruneSessionsBefore(cutoffEpochMs: Long)

    @Query("DELETE FROM traffic_samples")
    suspend fun clearSamples()

    @Query("DELETE FROM session_summaries")
    suspend fun clearSessions()
}

@Database(
    entities = [
        EncryptedProfileEntity::class,
        SessionSummaryEntity::class,
        TrafficSampleEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun statsDao(): StatsDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ssh_vpn_local.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
