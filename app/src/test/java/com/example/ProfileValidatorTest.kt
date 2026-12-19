package com.example

import com.example.config.ProfileValidator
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
}
