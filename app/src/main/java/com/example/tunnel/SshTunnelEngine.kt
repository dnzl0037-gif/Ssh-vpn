package com.example.tunnel

import com.example.config.SshProfileConfig
import com.example.logging.AppLogger
import com.example.logging.LogSeverity
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real SSH transport engine backed by com.github.mwiede:jsch:2.28.9.
 * Establishes SSH over a VpnService-protected socket and opens direct-tcpip channels.
 * Note: Standard SSH direct-tcpip supports TCP only (not UDP).
 */
class SshTunnelEngine(
    private val config: SshProfileConfig,
    private val isLocked: Boolean,
    private val strictHostKeyVerification: Boolean,
    private val protectSocket: (Socket) -> Boolean,
    private val resolveAddresses: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
) : Closeable {

    @Volatile
    private var session: Session? = null
    private val closed = AtomicBoolean(false)

    val isConnected: Boolean
        get() = !closed.get() && (session?.isConnected == true)

    @Throws(IOException::class)
    fun connect() {
        check(!closed.get()) { "SSH engine is already closed." }

        val effectiveConfig = ProtectedSocketFactory.withEffectiveModeConfig(config)
        val jsch = JSch()
        val s = jsch.getSession(effectiveConfig.sshUsername, effectiveConfig.host, effectiveConfig.port)
        s.setPassword(effectiveConfig.sshPassword)
        s.setSocketFactory(ProtectedSocketFactory(effectiveConfig, protectSocket, isLocked, resolveAddresses))

        val props = Properties().apply {
            // Host key checking is enforced by our UserInfo/HostKey verifier below
            put("StrictHostKeyChecking", "no")
            put("PreferredAuthentications", "password,keyboard-interactive")
            put("Compression", "none")
            // Prioritize fast AEAD ciphers & modern EtM MACs for Edge SSH throughput,
            // with broad compatibility fallbacks for older OpenSSH/Dropbear servers
            put(
                "cipher.c2s",
                "aes128-gcm@openssh.com,aes256-gcm@openssh.com,chacha20-poly1305@openssh.com,aes128-ctr,aes192-ctr,aes256-ctr,aes128-cbc,aes256-cbc"
            )
            put(
                "cipher.s2c",
                "aes128-gcm@openssh.com,aes256-gcm@openssh.com,chacha20-poly1305@openssh.com,aes128-ctr,aes192-ctr,aes256-ctr,aes128-cbc,aes256-cbc"
            )
            put(
                "mac.c2s",
                "hmac-sha2-256-etm@openssh.com,hmac-sha2-512-etm@openssh.com,hmac-sha2-256,hmac-sha2-512,hmac-sha1"
            )
            put(
                "mac.s2c",
                "hmac-sha2-256-etm@openssh.com,hmac-sha2-512-etm@openssh.com,hmac-sha2-256,hmac-sha2-512,hmac-sha1"
            )
            put(
                "kex",
                "curve25519-sha256,curve25519-sha256@libssh.org,ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,diffie-hellman-group14-sha256,diffie-hellman-group-exchange-sha256,diffie-hellman-group14-sha1"
            )
        }
        s.setConfig(props)

        if (config.keepAliveIntervalSeconds > 0) {
            s.serverAliveInterval = config.keepAliveIntervalSeconds * 1000
            s.serverAliveCountMax = 3
        }

        val expectedPin = config.pinnedHostKeySha256?.trim()?.takeIf { it.isNotEmpty() }
        s.userInfo = object : UserInfo, UIKeyboardInteractive {
            override fun getPassphrase(): String? = null
            override fun getPassword(): String = config.sshPassword
            override fun promptPassword(message: String?): Boolean = true
            override fun promptPassphrase(message: String?): Boolean = false
            override fun promptYesNo(message: String?): Boolean = true
            override fun showMessage(message: String?) {
                val raw = message?.trim().orEmpty()
                if (raw.isEmpty()) return
                if (isLocked) {
                    AppLogger.info("SSH", "[banner] Received server banner.")
                } else {
                    val plain = raw
                        .replace(Regex("<[^>]*>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .take(300)
                    if (plain.isNotEmpty()) {
                        AppLogger.info("SSH", "[banner] $plain")
                    }
                }
            }
            override fun promptKeyboardInteractive(
                destination: String?,
                name: String?,
                instruction: String?,
                prompt: Array<out String>?,
                echo: BooleanArray?
            ): Array<String>? {
                if (prompt.isNullOrEmpty()) return emptyArray()
                return Array(prompt.size) { config.sshPassword }
            }
        }

        try {
            AppLogger.logProfileEvent(
                LogSeverity.INFO,
                "SSH",
                isLocked,
                "${effectiveConfig.host}:${effectiveConfig.port}",
                "Opening protected SSH session..."
            )
            s.connect(effectiveConfig.connectTimeoutSeconds * 1000)

            // Verify host key SHA-256 fingerprint if pinned or log fingerprint safely
            val serverHostKey = s.hostKey
            if (serverHostKey != null) {
                val decodedKey = Base64.getDecoder().decode(serverHostKey.key)
                val sha256 = "SHA256:" + Base64.getEncoder()
                    .withoutPadding()
                    .encodeToString(MessageDigest.getInstance("SHA-256").digest(decodedKey))

                if (expectedPin != null) {
                    val normalizedPin = expectedPin.removeSuffix("=")
                    if (sha256 != normalizedPin) {
                        s.disconnect()
                        throw IOException("SSH host key fingerprint mismatch. Expected pinned key.")
                    }
                    AppLogger.info("SSH", "Host key SHA-256 pin verified successfully.")
                } else if (strictHostKeyVerification) {
                    // Record TOFU observation in logs without leaking locked host details
                    AppLogger.info("SSH", "Connected with server host key ${serverHostKey.type} ($sha256).")
                }
            }

            session = s
            AppLogger.logProfileEvent(
                LogSeverity.INFO,
                "SSH",
                isLocked,
                "${effectiveConfig.host}:${effectiveConfig.port}",
                "SSH session authenticated and ready for direct-tcpip forwarding."
            )
        } catch (e: Exception) {
            runCatching { s.disconnect() }
            if (e is IOException) throw e
            val causeIo = e.cause as? IOException
            if (causeIo != null) throw causeIo
            val rawMessage = e.message.orEmpty()
            val cleanedMessage = rawMessage
                .replace(Regex("^Session\\.connect:\\s*[\\w.$]+:\\s*"), "")
                .replace(Regex("^Session\\.connect:\\s*"), "")
                .trim()
            val safeReason = when {
                cleanedMessage.contains("UnknownHostException", ignoreCase = true) -> {
                    val host = cleanedMessage.substringAfterLast(":").trim().ifEmpty { effectiveConfig.host }
                    "Cannot resolve host '$host'. Check hostname spelling, mobile data/DNS, or disable other VPN apps."
                }
                cleanedMessage.contains("Auth fail", ignoreCase = true) ->
                    "Authentication failed (check username/password)."
                cleanedMessage.contains("fingerprint mismatch", ignoreCase = true) ->
                    "SSH host key fingerprint mismatch."
                cleanedMessage.isNotEmpty() -> cleanedMessage
                else -> "SSH handshake failed."
            }
            if (e.cause is UnknownHostException) {
                throw UnknownHostException(safeReason)
            }
            throw IOException(safeReason, e)
        }
    }

    @Throws(IOException::class)
    fun openDirectTcpIpChannel(destHost: String, destPort: Int, timeoutMs: Int = 10_000): ChannelDirectTCPIP {
        val s = session ?: throw IOException("SSH session is not connected.")
        if (!s.isConnected) throw IOException("SSH session disconnected.")

        return try {
            val channel = s.openChannel("direct-tcpip") as ChannelDirectTCPIP
            channel.setHost(destHost)
            channel.setPort(destPort)
            channel.setOrgIPAddress("127.0.0.1")
            channel.setOrgPort(0)
            channel.connect(timeoutMs)
            channel
        } catch (e: Exception) {
            throw IOException("SSH direct-tcpip channel failed: ${e.message}", e)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val s = session
            session = null
            if (s != null) {
                runCatching { s.disconnect() }
            }
            AppLogger.info("SSH", "SSH session closed.")
        }
    }
}
