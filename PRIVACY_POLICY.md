# Privacy Policy — SSH VPN

SSH VPN contains **no analytics, advertising, crash-reporting, or telemetry SDKs**.

- **Network activity**: Contacts only the SSH server profile you configure, destinations requested by your device's apps through the tunnel, and the HTTPS health-check URL you configure.
- **Local storage**: Profiles are stored encrypted at rest using Android Keystore AES-256-GCM inside a local Room database excluded from cloud backups and device transfers. Traffic history and settings remain on-device.
- **Logs & diagnostics**: Diagnostic logs stay in a bounded in-memory ring buffer (1,000 entries). Credentials, tokens, and locked-profile identifiers are redacted by construction. Diagnostic exports only occur when explicitly initiated and reviewed by the user.
- **Exported bundles**: Passphrases used for `.sshvpn` exports are never stored or transmitted.
