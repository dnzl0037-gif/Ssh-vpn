package com.example

import com.example.config.AlpnOption
import com.example.config.ConnectionMode
import com.example.config.EclipseConfig
import com.example.config.SshConnectionMethod
import com.example.config.SshProfileConfig
import com.example.config.TlsVersionOption
import com.example.tunnel.ProtectedSocketFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EclipseTransportMappingTest {
    @Test
    fun eclipseModeIsLiveAndHasNoMissingCoreHint() {
        assertTrue(ConnectionMode.ECLIPSE.isEngineImplemented)
        assertEquals("Live Engine", ConnectionMode.ECLIPSE.engineBadge)
        assertNull(ConnectionMode.ECLIPSE.requiredCoreHint)
    }

    @Test
    fun mapsEclipseConfigToWebSocketTlsTransport() {
        val raw = SshProfileConfig(
            connectionMode = ConnectionMode.ECLIPSE.wireType,
            host = "placeholder.example",
            port = 22,
            sshUsername = "alice",
            sshPassword = "secret",
            eclipseConfig = EclipseConfig(
                address = "edge.example.com",
                port = 443,
                hostHeader = "ws.example.com",
                useTls = true,
                sni = "sni.example.com",
                tlsVersion = TlsVersionOption.TLS_1_3.wireType,
                alpn = AlpnOption.HTTP_1_1.wireType,
                wsPath = "/tunnel",
                certPinSha256 = "00".repeat(32)
            )
        )

        val effective = ProtectedSocketFactory.withEffectiveModeConfig(raw)
        assertEquals("edge.example.com", effective.host)
        assertEquals(443, effective.port)
        assertEquals(SshConnectionMethod.WEBSOCKET_TLS, effective.resolvedMethod)
        assertTrue(effective.effectiveTlsEnabled)
        assertEquals("sni.example.com", effective.tlsServerName)
        assertEquals("ws.example.com", effective.wsHostHeader)
        assertEquals("/tunnel", effective.wsPath)
        assertEquals(TlsVersionOption.TLS_1_3.wireType, effective.tlsVersion)
        assertEquals(AlpnOption.HTTP_1_1.wireType, effective.alpn)
        assertEquals("00".repeat(32), effective.certPinSha256)
        assertTrue(effective.separateSniHost)

        val (wsHost, embeddedPath) = ProtectedSocketFactory.resolveWsHostAndPath(effective, effective.host)
        assertEquals("ws.example.com", wsHost)
        assertNull(embeddedPath)
        assertEquals("sni.example.com", ProtectedSocketFactory.resolveSniHost(effective, effective.host, wsHost))
        assertEquals(listOf("/tunnel"), ProtectedSocketFactory.resolveCandidateWsPaths(effective, embeddedPath))
    }

    @Test
    fun eclipseUsesFallbackPathsWhenDefaultRootPathIsSet() {
        val raw = SshProfileConfig(
            connectionMode = ConnectionMode.ECLIPSE.wireType,
            host = "edge.example.com",
            port = 443,
            eclipseConfig = EclipseConfig(
                address = "edge.example.com",
                port = 443,
                useTls = false,
                wsPath = "/"
            )
        )
        val effective = ProtectedSocketFactory.withEffectiveModeConfig(raw)
        assertEquals(SshConnectionMethod.WEBSOCKET, effective.resolvedMethod)
        assertEquals(
            ProtectedSocketFactory.EDGE_WS_FALLBACK_PATHS,
            ProtectedSocketFactory.resolveCandidateWsPaths(effective, null)
        )
    }
}
