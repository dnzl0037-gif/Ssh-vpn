package com.example.logging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class LogSeverity(val label: String) {
    DEBUG("DEBUG"),
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR")
}

data class LogEntry(
    val id: Long,
    val timestampEpochMs: Long,
    val formattedTime: String,
    val severity: LogSeverity,
    val tag: String,
    val message: String
)

/**
 * Bounded, local-only in-memory ring buffer (max 1000 entries).
 * Uses redaction by construction: callers must never pass credentials, tokens,
 * raw JSON, or locked-profile identifiers.
 */
object AppLogger {
    const val MAX_ENTRIES = 1000

    private val timeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private var nextId = 1L

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun debug(tag: String, message: String) = log(LogSeverity.DEBUG, tag, message)
    fun info(tag: String, message: String) = log(LogSeverity.INFO, tag, message)
    fun warn(tag: String, message: String) = log(LogSeverity.WARN, tag, message)
    fun error(tag: String, message: String) = log(LogSeverity.ERROR, tag, message)

    /**
     * Logs a profile-scoped event with redaction by construction.
     * Locked profiles never emit host, port, username, or remarks.
     */
    fun logProfileEvent(
        severity: LogSeverity,
        tag: String,
        isLocked: Boolean,
        unlockedEndpointLabel: String,
        eventDescription: String
    ) {
        val label = if (isLocked) "Locked configuration" else unlockedEndpointLabel
        log(severity, tag, "[$label] $eventDescription")
    }

    fun newDiagnosticId(): String = UUID.randomUUID().toString().take(8).uppercase()

    fun log(severity: LogSeverity, tag: String, message: String) {
        val sanitized = scrubResidualSecrets(message)
        val now = System.currentTimeMillis()
        val entry = LogEntry(
            id = synchronized(lock) { nextId++ },
            timestampEpochMs = now,
            formattedTime = timeFormatter.format(Instant.ofEpochMilli(now)),
            severity = severity,
            tag = tag.take(24),
            message = sanitized.take(512)
        )
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _entries.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    fun exportRedactedText(
        appVersion: String,
        androidVersion: String,
        activeProtocol: String,
        connectionState: String
    ): String {
        val snapshot = synchronized(lock) { buffer.toList() }
        return buildString {
            appendLine("=== SSH VPN Diagnostic Export (Redacted) ===")
            appendLine("Generated: ${Instant.now()}")
            appendLine("App Version: $appVersion")
            appendLine("Android: $androidVersion")
            appendLine("Protocol: $activeProtocol")
            appendLine("State: $connectionState")
            appendLine("Entries: ${snapshot.size}/$MAX_ENTRIES")
            appendLine("Notice: Passwords, keys, tokens, and locked-profile metadata are excluded.")
            appendLine("--------------------------------------------")
            snapshot.forEach { e ->
                appendLine("${e.formattedTime} [${e.severity.label}] ${e.tag}: ${e.message}")
            }
        }
    }

    private val passwordPattern = Regex("""(?i)(password|passwd|secret|token|authorization|private.?key)\s*[:=]\s*\S+""")

    private fun scrubResidualSecrets(input: String): String {
        return input.replace(passwordPattern) { match ->
            val key = match.groupValues[1]
            "$key=[REDACTED]"
        }
    }
}
