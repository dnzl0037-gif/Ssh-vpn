# SSH VPN

Production-oriented Android `VpnService` client for authorized SSH TCP tunneling, built with **Kotlin**, **Jetpack Compose**, and **Material 3**.

## Architecture Decision Record (ADR)

| Component | Chosen Library / API | Exact Version | License | ABIs | Capabilities & Rationale |
|---|---|---|---|---|---|
| SSH Transport | `com.github.mwiede:jsch` | `2.28.9` | BSD-style / ISC | Pure Java (all ABIs) | Actively maintained fork of JSch supporting modern OpenSSH algorithms (`rsa-sha2-256`, `rsa-sha2-512`), zero mandatory runtime deps, clean `SocketFactory` hook for `VpnService.protect()` before connect. |
| Local SOCKS5 Bridge | `LocalSocks5Server` (in-repo) | v1 | Project license | Pure Kotlin | Loopback-only (`127.0.0.1`) RFC 1928 TCP CONNECT (IPv4/IPv6/domain). Explicitly rejects UDP ASSOCIATE with `REP=0x07`. |
| TUN Packet Bridge | `TunPacketBridge` (in-repo) | v1 | Project license | Pure Kotlin | User-space IPv4 TCP + DNS-over-TCP (port 53) bridge on `ParcelFileDescriptor`. Drops non-DNS UDP and IPv6 blackhole packets explicitly. |
| Health Check | `com.squareup.okhttp3:okhttp` | `4.10.0` | Apache 2.0 | Pure JVM | HTTPS-only check strictly routed through `127.0.0.1:<socksPort>` with default TLS certificate/hostname validation. |
| Config Parsing | `com.squareup.moshi:moshi-kotlin` | `1.15.2` | Apache 2.0 | Pure JVM | Strict schema validation, unknown-field rejection, explicit legacy v0->v1 migration. |
| Local Persistence | AndroidX Room + DataStore | `2.7.0` / `1.1.7` | Apache 2.0 | All | Encrypted profiles (Keystore AES-256-GCM AAD envelope), 30-day traffic stats, theme & settings. |
| Xray / sing-box | **Deferred** | — | — | — | No unverified native binary bundled. Deliver verified SSH TCP first before integrating an audited native core. |

## SDK & Foreground Service Compliance

- `minSdk`: `26` (Android 8.0)
- `compileSdk` / `targetSdk`: `37`
- `VpnService` uses `android:foregroundServiceType="specialUse"` with `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="vpn" />` per official AOSP ToyVpn and Android 14–16 documentation (`dataSync` is avoided because of Android 15+ 6-hour limits; `systemExempted` is reserved for system apps).

## Protocol Capability Matrix

| Protocol | TCP | UDP | IPv4 | IPv6 | DNS | Status |
|---|---|---|---|---|---|---|
| SSH Direct / HTTP Proxy / TLS Proxy | Supported | Unsupported | Supported | Blocked (`::/0` leak guard) | DNS-over-TCP (port 53) | Implemented |
| SSH over TLS (stunnel) + Cert Pin | Supported | Unsupported | Supported | Blocked (`::/0` leak guard) | DNS-over-TCP (port 53) | Implemented |
| SSH over WebSocket & Edge SSH (WS/TLS) | Supported | Unsupported | Supported | Blocked (`::/0` leak guard) | DNS-over-TCP (port 53) | Implemented |
| Xray (VLESS / VMess / Trojan / Shadowsocks) | Config only | Config only | Config only | Config only | Config only | Core not bundled |
| OpenVPN / WireGuard / AmneziaWG | Config only | Config only | Config only | Config only | Config only | Core not bundled |
| SlowDNS / ECLIPSE / UDP Custom / QUICStorm / XHTTP / Stripe / EtherNova | Config only | Config only | Config only | Config only | Config only | Core not bundled |

## Optional Transport Modes

- **HTTP / TLS Proxy (`http-proxy`, `tls-proxy`)**: Connects to an optional proxy host/port using `HTTP CONNECT` or a bounded custom prelude template (`[host]`, `[port]`, `[crlf]`, `[lf]`).
- **TLS (stunnel) & Certificate Pinning (`tls-stunnel`)**: Strict platform TLS verification with selectable TLS version (`Both`, `TLS 1.2`, `TLS 1.3`), ALPN (`Default`, `h2`, `http/1.1`, `h2, http/1.1`), SNI routing name, and optional SHA-256 certificate pinning. Self-signed certificates are rejected unless an independently verified SHA-256 pin matches.
- **WebSocket & Edge SSH (`websocket`, `websocket-tls`, `edge-ssh`)**: RFC 6455 binary WebSocket client framing SSH over protected TCP/TLS sockets with distinct SNI and HTTP `Host` headers plus custom paths. Raw IP spoofing (fake TTL) is not supported on non-root Android sockets and is omitted.
- **Multi-Protocol Share-Link Parser**: Imports `vless://`, `vmess://`, `trojan://`, and `ss://` URIs into Keystore-encrypted Xray profiles. Non-SSH modes stay clearly marked **Config Ready** until their native transport cores are bundled and audited.

## Security Model & Honest Limitations

- **Encrypted at rest**: Android Keystore AES-256-GCM with fresh random nonce and metadata AAD (`id`, `isLocked`, `isDeviceBound`, `expiresAtUtcEpochMs`). Cloud backup and device transfer are disabled (`allowBackup="false"` + XML excludes).
- **Portable bundle (`.sshvpn` / `SVPN` v1)**: PBKDF2-HMAC-SHA-256 (210,000 iterations, 32-byte salt) wraps a random 256-bit AES-GCM DEK. Header prefix is authenticated via AAD. Anyone with the passphrase can decrypt a portable export.
- **Locked profiles**: UI/access-control restriction only. Hides fields and blocks edit/export in normal UI flows, but is **not** cryptographically unrecoverable on rooted devices or modified APKs.
- **Device binding & expiry**: Device binding uses a random Keystore-protected install ID (reinstall/reset invalidates it). Offline expiry depends on the device clock.

## Build & Test Commands

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:lintDebug
```

## Release Signing (GitHub Actions)

Configure these repository secrets before triggering `.github/workflows/release.yml`:
- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_STORE_PASSWORD`
- `ANDROID_KEY_PASSWORD`
- `ANDROID_KEY_ALIAS`

## DNS / IPv6 Leak Testing Procedure

1. Connect to an authorized SSH server and wait for **Connected** (HTTPS health check passed via SOCKS5).
2. Confirm non-DNS UDP drop counter increments if apps attempt QUIC/UDP traffic.
3. Verify external IPv4 matches the SSH server egress IP, DNS resolver matches your remote DNS server, and IPv6 requests do not bypass the VPN (`::/0` blackhole route).
4. Test behavior with Android **Always-on VPN** and **Block connections without VPN** enabled in OS VPN Settings.
