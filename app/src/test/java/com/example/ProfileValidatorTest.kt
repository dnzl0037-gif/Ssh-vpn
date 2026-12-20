package com.example

import com.example.config.ConnectionMode
import com.example.config.ProfileValidator
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.config.ValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileValidatorTest {
    @Test
    fun validConfigPasses() {
        val cfg = SshProfileConfig(
            remarks = "Lab SSH",
            host = "vpn.example.com",
            port = 22,
            sshUsername = "alice",
            sshPassword = "StrongPassword123!"
        )
        val result = ProfileValidator.validate(cfg)
        assertTrue(result is ValidationResult.Valid)
    }

    @Test
    fun edgeSshWebSocketProfilesStayWebSocketAndNormalizePath() {
        val plain = ProfileValidator.validate(
            SshProfileConfig(
                connectionMode = ConnectionMode.EDGE_SSH.wireType,
                connectionMethod = SshConnectionMethod.WEBSOCKET.wireType,
                host = "edge.example.com",
                port = 443,
                sshUsername = "user",
                sshPassword = "pw",
                wsPath = "ssh-ws"
            )
        )
        assertTrue(plain is ValidationResult.Valid)
        val plainCfg = (plain as ValidationResult.Valid).value
        assertEquals(SshConnectionMethod.WEBSOCKET.wireType, plainCfg.connectionMethod)
        assertEquals("/ssh-ws", plainCfg.wsPath)

        val tls = ProfileValidator.validate(
            SshProfileConfig(
                type = "ssh-tls",
                connectionMode = ConnectionMode.EDGE_SSH.wireType,
                connectionMethod = SshConnectionMethod.WEBSOCKET_TLS.wireType,
                host = "edge.example.com",
                port = 443,
                tlsEnabled = true,
                tlsServerName = "sni.example.com",
                wsHostHeader = "cdn.example.com",
                sshUsername = "user",
                sshPassword = "pw"
            )
        )
        assertTrue(tls is ValidationResult.Valid)
        assertEquals(
            SshConnectionMethod.WEBSOCKET_TLS.wireType,
            (tls as ValidationResult.Valid).value.connectionMethod
        )
    }

    @Test
    fun legacyJsonWithoutSchemaVersionMigratesToV1() {
        val json = """
            {
              "type": "ssh",
              "remarks": "Legacy",
              "host": "198.51.100.10",
              "port": 2222,
              "sshUsername": "user1",
              "sshPassword": "SecretValueNeverEcho"
            }
        """.trimIndent()
        val result = ProfileValidator.parseAndValidateJson(json)
        assertTrue(result is ValidationResult.Valid)
        val valid = (result as ValidationResult.Valid).value
        assertEquals(SshProfileConfig.CURRENT_SCHEMA_VERSION, valid.schemaVersion)
        assertEquals(2222, valid.port)
    }

    @Test
    fun unknownFieldIsRejected() {
        val json = """
            {
              "type": "ssh",
              "host": "vpn.example.com",
              "port": 22,
              "sshUsername": "alice",
              "sshPassword": "pw",
              "dangerousExec": "/bin/sh"
            }
        """.trimIndent()
        val result = ProfileValidator.parseAndValidateJson(json)
        assertTrue(result is ValidationResult.Invalid)
        val issues = (result as ValidationResult.Invalid).issues
        assertTrue(issues.any { it.fieldPath == "$.dangerousExec" })
    }

    @Test
    fun errorMessagesNeverEchoPassword() {
        val secret = "SuperSecretPasswordXYZ999"
        val cfg = SshProfileConfig(
            host = "invalid host with spaces",
            port = 99999,
            sshUsername = "bob",
            sshPassword = secret + "x".repeat(600)
        )
        val result = ProfileValidator.validate(cfg)
        assertTrue(result is ValidationResult.Invalid)
        val joined = (result as ValidationResult.Invalid).issues.joinToString { "${it.fieldPath}: ${it.message}" }
        assertFalse(joined.contains(secret))
    }

    @Test
    fun payloadTemplateValidatesAllowedTokensAndExpandsCorrectly() {
        val expanded = ProfileValidator.expandPayloadTemplate(
            template = "GET / HTTP/1.1[crlf]Host: [host]:[port][crlf][crlf]",
            host = "proxy.example.com",
            port = 443
        )
        assertEquals(
            "GET / HTTP/1.1\r\nHost: proxy.example.com:443\r\n\r\n",
            String(expanded, Charsets.US_ASCII)
        )

        val bad = ProfileValidator.validate(
            SshProfileConfig(
                host = "proxy.example.com",
                sshUsername = "alice",
                sshPassword = "pw",
                payloadHost = "GET /[evil_token] HTTP/1.1[crlf]"
            )
        )
        assertTrue(bad is ValidationResult.Invalid)
    }

    @Test
    fun sniWithoutTlsIsRejected() {
        val res = ProfileValidator.validate(
            SshProfileConfig(
                host = "vpn.example.com",
                sshUsername = "alice",
                sshPassword = "pw",
                tlsEnabled = false,
                tlsServerName = "sni.example.com"
            )
        )
        assertTrue(res is ValidationResult.Invalid)
    }

    @Test
    fun allowInsecureWithoutCertPinIsRejected() {
        val res = ProfileValidator.validate(
            SshProfileConfig(
                host = "vpn.example.com",
                port = 443,
                sshUsername = "alice",
                sshPassword = "pw",
                tlsEnabled = true,
                allowInsecureWithPin = true,
                certPinSha256 = null
            )
        )
        assertTrue(res is ValidationResult.Invalid)
    }

    @Test
    fun allowInsecureWithValidSha256HexPinPasses() {
        val pin = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val res = ProfileValidator.validate(
            SshProfileConfig(
                host = "edge.example.com",
                port = 443,
                sshUsername = "alice",
                sshPassword = "pw",
                tlsEnabled = true,
                connectionMethod = "websocket-tls",
                wsPath = "/ssh",
                wsHostHeader = "backend.example.com",
                tlsServerName = "sni.example.com",
                certPinSha256 = pin,
                allowInsecureWithPin = true
            )
        )
        assertTrue(res is ValidationResult.Valid)
    }

    @Test
    fun slowDnsDohRequiresHttpsUrl() {
        val bad = ProfileValidator.validate(
            SshProfileConfig(
                connectionMode = "slowdns",
                slowDnsConfig = com.example.config.SlowDnsConfig(
                    engine = "ssh",
                    resolverType = "doh",
                    dnsResolver = "http://dns.google/dns-query",
                    tunnelDomain = "t.example.com",
                    serverPublicKey = "0123456789abcdef0123456789abcdef"
                )
            )
        )
        assertTrue(bad is ValidationResult.Invalid)

        val good = ProfileValidator.validate(
            SshProfileConfig(
                connectionMode = "slowdns",
                slowDnsConfig = com.example.config.SlowDnsConfig(
                    engine = "ssh",
                    resolverType = "doh",
                    dnsResolver = "https://dns.google/dns-query",
                    tunnelDomain = "t.example.com",
                    serverPublicKey = "0123456789abcdef0123456789abcdef"
                )
            )
        )
        assertTrue(good is ValidationResult.Valid)
    }
    @Test
    fun edgeSshEndpointAndSshDestinationSurviveJsonRoundTrip() {
        val config = SshProfileConfig(
            connectionMode = ConnectionMode.EDGE_SSH.wireType,
            host = "edge.example.com",
            port = 443,
            sshHost = "ssh.example.com",
            sshPort = 22,
            tlsEnabled = true,
            tlsServerName = "sni.example.com",
            wsHostHeader = "cdn.example.com",
            sshUsername = "user",
            sshPassword = "pw"
        )

        val normalized = ProfileValidator.validate(config)
        assertTrue(normalized is ValidationResult.Valid)
        val json = ProfileValidator.toJson((normalized as ValidationResult.Valid).value)
        val restored = ProfileValidator.parseAndValidateJson(json)

        assertTrue(restored is ValidationResult.Valid)
        val reloaded = (restored as ValidationResult.Valid).value
        assertEquals("edge.example.com", reloaded.host)
        assertEquals(443, reloaded.port)
        assertEquals("ssh.example.com", reloaded.sshHost)
        assertEquals(22, reloaded.sshPort)
        assertEquals("sni.example.com", reloaded.tlsServerName)
        assertEquals("cdn.example.com", reloaded.wsHostHeader)
    }

}
