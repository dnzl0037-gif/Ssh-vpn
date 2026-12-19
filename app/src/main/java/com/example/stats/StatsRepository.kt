package com.example.stats

import com.example.storage.SessionSummaryEntity
import com.example.storage.StatsDao
import com.example.storage.TrafficSampleEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class TrafficPoint(
    val timestampEpochMs: Long,
    val downloadBps: Long,
    val uploadBps: Long,
    val isGapMarker: Boolean = false
)

data class LiveStatsSnapshot(
    val sessionId: Long? = null,
    val sessionStartedAtEpochMs: Long? = null,
    val durationSeconds: Long = 0,
    val downloadRateBps: Long = 0,
    val uploadRateBps: Long = 0,
    val totalDownloadedBytes: Long = 0,
    val totalUploadedBytes: Long = 0,
    val avgDownloadBps: Long = 0,
    val avgUploadBps: Long = 0,
    val peakDownloadBps: Long = 0,
    val peakDownloadTimeEpochMs: Long = 0,
    val peakUploadBps: Long = 0,
    val peakUploadTimeEpochMs: Long = 0,
    val droppedUdpPackets: Long = 0,
    val recentPoints: List<TrafficPoint> = emptyList()
)

/**
 * Counts bytes directly at the SOCKS5/SSH tunnel boundary (payload bytes carried inside
 * the encrypted SSH stream — excludes SSH framing overhead unless noted).
 * Samples at 1-second intervals and persists aggregated records in Room.
 */
class StatsRepository(private val statsDao: StatsDao) {
    private val dlBytesCounter = AtomicLong(0L)
    private val ulBytesCounter = AtomicLong(0L)
    private val droppedUdpCounter = AtomicLong(0L)

    private var lastSampleDl = 0L
    private var lastSampleUl = 0L
    private var currentSessionId: Long? = null
    private var sessionStartMs: Long = 0L
    private var peakDlBps = 0L
    private var peakDlTimeMs = 0L
    private var peakUlBps = 0L
    private var peakUlTimeMs = 0L
    private var sampleTickCount = 0

    private val recentWindow = ArrayDeque<TrafficPoint>(MAX_LIVE_WINDOW_POINTS)

    private val _liveStats = MutableStateFlow(LiveStatsSnapshot())
    val liveStats: StateFlow<LiveStatsSnapshot> = _liveStats.asStateFlow()

    val sessionHistoryFlow: Flow<List<SessionSummaryEntity>> = statsDao.observeSessions()

    fun samplesSince(sinceEpochMs: Long): Flow<List<TrafficSampleEntity>> =
        statsDao.observeSamplesSince(sinceEpochMs)

    fun recordDownloaded(bytes: Long) {
        if (bytes > 0) dlBytesCounter.addAndGet(bytes)
    }

    fun recordUploaded(bytes: Long) {
        if (bytes > 0) ulBytesCounter.addAndGet(bytes)
    }

    fun recordDroppedUdp() {
        droppedUdpCounter.incrementAndGet()
    }

    suspend fun startSession(
        profileId: String,
        profileDisplayLabel: String,
        protocolLabel: String,
        wasResumed: Boolean
    ): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!wasResumed) {
            dlBytesCounter.set(0L)
            ulBytesCounter.set(0L)
            droppedUdpCounter.set(0L)
            lastSampleDl = 0L
            lastSampleUl = 0L
            peakDlBps = 0L
            peakDlTimeMs = 0L
            peakUlBps = 0L
            peakUlTimeMs = 0L
            sampleTickCount = 0
            recentWindow.clear()
            sessionStartMs = now
        }
        val id = statsDao.insertSession(
            SessionSummaryEntity(
                profileId = profileId,
                profileDisplayLabel = profileDisplayLabel,
                protocolLabel = protocolLabel,
                startedAtEpochMs = if (wasResumed && sessionStartMs > 0) sessionStartMs else now,
                endedAtEpochMs = null,
                downloadedBytes = dlBytesCounter.get(),
                uploadedBytes = ulBytesCounter.get(),
                peakDownloadBps = peakDlBps,
                peakDownloadTimeEpochMs = peakDlTimeMs,
                peakUploadBps = peakUlBps,
                peakUploadTimeEpochMs = peakUlTimeMs,
                droppedUdpPackets = droppedUdpCounter.get(),
                wasResumed = wasResumed
            )
        )
        currentSessionId = id
        _liveStats.value = _liveStats.value.copy(
            sessionId = id,
            sessionStartedAtEpochMs = sessionStartMs
        )
        id
    }

    /**
     * Called every 1 second by the foreground service while connected.
     * Writes durable samples every 5 seconds (and updates session summary) to limit DB writes.
     */
    suspend fun tickSample() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val totalDl = dlBytesCounter.get()
        val totalUl = ulBytesCounter.get()
        val dropped = droppedUdpCounter.get()

        val dlDelta = (totalDl - lastSampleDl).coerceAtLeast(0L)
        val ulDelta = (totalUl - lastSampleUl).coerceAtLeast(0L)
        lastSampleDl = totalDl
        lastSampleUl = totalUl

        if (dlDelta > peakDlBps) {
            peakDlBps = dlDelta
            peakDlTimeMs = now
        }
        if (ulDelta > peakUlBps) {
            peakUlBps = ulDelta
            peakUlTimeMs = now
        }

        val point = TrafficPoint(now, dlDelta, ulDelta)
        synchronized(recentWindow) {
            if (recentWindow.size >= MAX_LIVE_WINDOW_POINTS) {
                recentWindow.removeFirst()
            }
            recentWindow.addLast(point)
        }

        val durationSec = if (sessionStartMs > 0) ((now - sessionStartMs) / 1000L).coerceAtLeast(1L) else 0L
        val avgDl = if (durationSec > 0) totalDl / durationSec else 0L
        val avgUl = if (durationSec > 0) totalUl / durationSec else 0L

        _liveStats.value = LiveStatsSnapshot(
            sessionId = currentSessionId,
            sessionStartedAtEpochMs = sessionStartMs.takeIf { it > 0 },
            durationSeconds = durationSec,
            downloadRateBps = dlDelta,
            uploadRateBps = ulDelta,
            totalDownloadedBytes = totalDl,
            totalUploadedBytes = totalUl,
            avgDownloadBps = avgDl,
            avgUploadBps = avgUl,
            peakDownloadBps = peakDlBps,
            peakDownloadTimeEpochMs = peakDlTimeMs,
            peakUploadBps = peakUlBps,
            peakUploadTimeEpochMs = peakUlTimeMs,
            droppedUdpPackets = dropped,
            recentPoints = synchronized(recentWindow) { recentWindow.toList() }
        )

        sampleTickCount++
        val sid = currentSessionId
        if (sid != null && sampleTickCount % PERSIST_EVERY_N_TICKS == 0) {
            statsDao.insertSample(
                TrafficSampleEntity(
                    sessionId = sid,
                    timestampEpochMs = now,
                    downloadBps = dlDelta,
                    uploadBps = ulDelta
                )
            )
            statsDao.updateSession(
                sessionId = sid,
                endedAtEpochMs = null,
                downloadedBytes = totalDl,
                uploadedBytes = totalUl,
                peakDownloadBps = peakDlBps,
                peakDownloadTimeEpochMs = peakDlTimeMs,
                peakUploadBps = peakUlBps,
                peakUploadTimeEpochMs = peakUlTimeMs,
                droppedUdpPackets = dropped
            )
        }
    }

    suspend fun finishSession() = withContext(Dispatchers.IO) {
        val sid = currentSessionId ?: return@withContext
        val now = System.currentTimeMillis()
        statsDao.updateSession(
            sessionId = sid,
            endedAtEpochMs = now,
            downloadedBytes = dlBytesCounter.get(),
            uploadedBytes = ulBytesCounter.get(),
            peakDownloadBps = peakDlBps,
            peakDownloadTimeEpochMs = peakDlTimeMs,
            peakUploadBps = peakUlBps,
            peakUploadTimeEpochMs = peakUlTimeMs,
            droppedUdpPackets = droppedUdpCounter.get()
        )
        currentSessionId = null
        _liveStats.value = _liveStats.value.copy(
            downloadRateBps = 0L,
            uploadRateBps = 0L
        )
    }

    suspend fun pruneOlderThan(retentionDays: Int) = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(retentionDays.toLong().coerceAtLeast(1L))
        statsDao.pruneSamplesBefore(cutoff)
        statsDao.pruneSessionsBefore(cutoff)
    }

    suspend fun clearAllHistory() = withContext(Dispatchers.IO) {
        statsDao.clearSamples()
        statsDao.clearSessions()
        synchronized(recentWindow) { recentWindow.clear() }
        _liveStats.value = LiveStatsSnapshot()
    }

    companion object {
        const val SAMPLE_INTERVAL_MS = 1000L
        const val PERSIST_EVERY_N_TICKS = 5
        const val MAX_LIVE_WINDOW_POINTS = 120
    }
}
