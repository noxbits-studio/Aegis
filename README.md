# Aegis

Aegis is a lightweight Android device integrity and privacy shield paired with a native **Jetpack Compose Material 3** companion app.

## Features

- **Integrity & TEE Engine:** Hardware attestation and device fingerprint management with clean, structured CLI output (`action.sh`).
- **Keybox Vault & Revocation Checker:** Inspect active X.509 attestation certificates, check Google revocation status, manage local profiles, and switch with auto-fallback.
- **Environment & Leak Auditor:** Built-in checks for SELinux mode, `ptrace_scope`, `keystore2` injection, recovery folder traces, ADB/Developer Options, and conflicting modules.
- **Unified App Isolation:** Manage target applications (`Auto`, `Generate !`, `Hack ?`) and Magisk/Zygisk DenyList from a single interface with quick filters.
- **Ad & Tracker Guard:** Systemless hosts blocklist management (GitHub raw sources) and quick Private DNS (DoT) switcher.
- **Backup & Restore:** Export and restore configuration archives (`.tar.gz`) directly to Downloads.
- **In-App Updates:** Automatic update checks via GitHub Releases with one-tap root auto-flashing (`ksud`, `apd`, `magisk`).
- **Multilingual Interface:** Supports Indonesian, English, Simplified Chinese, Spanish, Hindi, Arabic, and Brazilian Portuguese.

## Project Structure

- `app/` — Native Android companion application (Kotlin, Jetpack Compose Material 3, Java 17).
- `module/` — Root module scripts, configuration store (`aegis_store.sh`), and attestation/PIF engine adapters.

## Installation

1. Download the latest `Aegis-v*.zip` package from the **Releases** page.
2. Flash the ZIP archive in **Magisk**, **KernelSU**, or **APatch**.
3. Reboot your device. The companion app is installed automatically during flashing.

## Upstream Credits

Aegis builds upon and integrates components from open-source projects:

- **PlayIntegrityFork** (osm0sis, chiteroman & Displax) — GPL-3.0
- **PlayIntegrityFix (inject-s)** (chiteroman / KOWX712) — GPL-3.0
- **TEESimulator / TEESimulator-RS** (JingMatrix & contributors) — GPL-3.0
- **AndroidX & Jetpack Compose** (Google / AOSP) — Apache-2.0
- **Lucide Icons** (Lucide Contributors) — ISC
