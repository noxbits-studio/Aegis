package com.aegis.app

data class AegisConfig(
    val autoFp: Boolean = true,
    val autoKeybox: Boolean = true,
    val romSpoofBlock: Boolean = true,
    val spoofPatchProps: Boolean = false,
    val forcePatchProps: Boolean = false,
    val logcatCleanup: Boolean = true,
    val propUnify: Boolean = true,
    val denylistGms: Boolean = true,
    val autoTarget: Boolean = true,
    val hideRomMarkers: Boolean = false,
    val customKeybox: Boolean = false,
    val customPif: Boolean = false,
    val patchSystem: String = "",
    val patchVendor: String = "",
    val patchBoot: String = "",
    val intervalSec: Int = 3600,
    val keyboxUrl: String = DEFAULT_KEYBOX_URL,
) {
    companion object {
        const val DEFAULT_KEYBOX_URL =
            "https://gist.githubusercontent.com/noxbits-studio/3df96d7fefeb5ce699ed518b1b709fa6/raw"
    }
}

data class AegisSpoofFlags(
    val spoofBuild: Boolean = true,
    val spoofProps: Boolean = true,
    val spoofProvider: Boolean = false,
    val spoofVendingFinger: Boolean = true,
    val spoofSignature: Boolean = false,
    val spoofVendingSdk: Boolean = false,
)

data class TargetAppItem(
    val packageName: String,
    val appName: String,
    val isSystemApp: Boolean,
    val isForcedCore: Boolean,
    val enabled: Boolean,
    val mode: String = "auto", // "auto", "gen" (!), "hack" (?)
    val inDenyList: Boolean = false,
)

data class BetaCanaryItem(
    val codename: String,
    val model: String = "",
    val securityPatch: String = "",
    val buildId: String = "",
)

data class BetaCanaryCache(
    val updatedAt: String = "",
    val items: List<BetaCanaryItem> = emptyList(),
)

data class AegisSystemStatus(
    val rootGranted: Boolean = false,
    val moduleInstalled: Boolean = false,
    val moduleVersion: String = "v1.0.3-alpha",
    val keyboxPresent: Boolean = false,
    val keyboxValid: Boolean = false,
    val keyboxBytes: Long = 0L,
    val keyboxName: String = "",
    val teeAlive: Boolean = false,
    val pifPresent: Boolean = false,
    val pifName: String = "",
    val pifModel: String = "",
    val securityPatch: String = "",
    val targetCount: Int = 0,
    val denyListAvailable: Boolean = false,
    val denyListCount: Int = 0,
    val betaDevices: List<String> = emptyList(),
)

data class AdGuardStatus(
    val hostsEnabled: Boolean = false,
    val hostsMounted: Boolean = false,
    val blockedDomains: Int = 0,
    val hostsUrl: String = DEFAULT_HOSTS_URL,
    val hostsUpdatedAt: String = "",
    val privateDnsMode: String = "off",
    val privateDnsHost: String = "",
) {
    companion object {
        const val DEFAULT_HOSTS_URL =
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
        const val PRESET_ADAWAY_URL =
            "https://adaway.org/hosts.txt"
        const val PRESET_OISD_SMALL_URL =
            "https://small.oisd.nl/hosts"
    }
}

enum class KeyboxRevocationState {
    UNKNOWN,
    VALID,
    REVOKED,
    EXPIRED,
    INVALID,
    ERROR,
}

data class KeyboxInspection(
    val keyboxName: String = "",
    val ecKeyCount: Int = 0,
    val rsaKeyCount: Int = 0,
    val certCount: Int = 0,
    val serialHexes: List<String> = emptyList(),
    val revokedSerials: List<String> = emptyList(),
    val earliestExpiry: String = "",
    val isExpired: Boolean = false,
    val chainValid: Boolean = true,
    val rootType: String = "",
    val crlCheckedCount: Int = 0,
    val warnings: List<String> = emptyList(),
    val revocationState: KeyboxRevocationState = KeyboxRevocationState.UNKNOWN,
    val statusMessage: String = "",
    val checkedAt: String = "",
)

data class KeyboxVaultItem(
    val fileName: String,
    val sizeBytes: Long,
    val isActive: Boolean,
    val sha256Short: String = "",
)

enum class AuditSeverity {
    OK,
    WARN,
    CRITICAL,
}

data class AuditCheckItem(
    val id: String,
    val title: String,
    val detail: String,
    val severity: AuditSeverity,
)

data class EnvironmentAuditReport(
    val checks: List<AuditCheckItem> = emptyList(),
    val checkedAt: String = "",
) {
    val issueCount: Int get() = checks.count { it.severity != AuditSeverity.OK }
    val criticalCount: Int get() = checks.count { it.severity == AuditSeverity.CRITICAL }
}

data class AegisUiState(
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val busyMessage: String? = null,
    val config: AegisConfig = AegisConfig(),
    val spoofFlags: AegisSpoofFlags = AegisSpoofFlags(),
    val status: AegisSystemStatus = AegisSystemStatus(),
    val targetApps: List<TargetAppItem> = emptyList(),
    val actionOutput: String = "",
)

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val isSuccess: Boolean get() = exitCode == 0
}

data class AppUpdateInfo(
    val currentVersion: String = "",
    val latestTag: String = "",
    val title: String = "",
    val changelog: String = "",
    val zipUrl: String = "",
    val assetName: String = "",
    val assetSizeBytes: Long = 0L,
    val htmlUrl: String = "",
    val isUpdateAvailable: Boolean = false,
    val errorMessage: String = "",
)
