package com.aegis.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.os.LocaleListCompat
import com.aegis.app.ui.localization.SUPPORTED_APP_LANGUAGES
import com.aegis.app.ui.localization.activeLanguageShortBadge
import com.aegis.app.ui.localization.currentAppLanguageTag
import com.aegis.app.ui.localization.translateFormat
import com.aegis.app.ui.localization.translateText
import com.aegis.app.ui.localization.uiFormat
import com.aegis.app.ui.localization.uiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ActiveSheet {
    NONE,
    INTERVAL,
    TARGETS,
    APP_ISOLATION,
    KEYBOX,
    KEYBOX_VAULT,
    AD_GUARD,
    IMPORT_PIF,
    BETA_PIF,
    ACTION_LOG,
    LANGUAGE,
    CREDITS,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AegisAppScreen(
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    openUpdateRequested: Boolean = false,
    onConsumeOpenUpdate: () -> Unit = {},
) {
    // Observe configuration changes so language updates immediately across the screen
    LocalConfiguration.current

    val colors = LocalAegisColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var uiState by remember { mutableStateOf(AegisUiState()) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var activeSheet by remember { mutableStateOf(ActiveSheet.NONE) }
    var appSearchQuery by rememberSaveable { mutableStateOf("") }
    var appFilterMode by rememberSaveable { mutableIntStateOf(0) } // 0=All, 1=Enabled, 2=System
    var betaCache by remember { mutableStateOf(BetaCanaryCache()) }
    var betaLoading by remember { mutableStateOf(false) }
    var betaRefreshing by remember { mutableStateOf(false) }
    var auditReport by remember { mutableStateOf(EnvironmentAuditReport()) }
    var auditLoading by remember { mutableStateOf(false) }
    var keyboxInspection by remember { mutableStateOf(KeyboxInspection()) }
    var keyboxInspecting by remember { mutableStateOf(false) }
    var vaultItems by remember { mutableStateOf<List<KeyboxVaultItem>>(emptyList()) }
    var adGuardStatus by remember { mutableStateOf(AdGuardStatus()) }
    var adGuardLoading by remember { mutableStateOf(false) }
    var selectedAppForSheet by remember { mutableStateOf<TargetAppItem?>(null) }
    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateNeedsReboot by remember { mutableStateOf(false) }
    var updateFlashError by remember { mutableStateOf<String?>(null) }
    var rootDialogDismissed by rememberSaveable { mutableStateOf(false) }
    var checkingRoot by remember { mutableStateOf(false) }
    var updateNotifEnabled by remember {
        mutableStateOf(
            AegisUpdateNotifier.isEnabled(context) &&
                AegisUpdateNotifier.hasNotificationPermission(context)
        )
    }

    val prefs = remember {
        context.getSharedPreferences("aegis_prefs", android.content.Context.MODE_PRIVATE)
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            AegisUpdateNotifier.setEnabled(context, true)
            updateNotifEnabled = true
            scope.launch {
                snackbarHostState.showSnackbar(translateText("Notifikasi pembaruan diaktifkan"))
            }
        } else {
            AegisUpdateNotifier.setEnabled(context, false)
            updateNotifEnabled = false
            scope.launch {
                snackbarHostState.showSnackbar(translateText("Izin notifikasi ditolak"))
            }
        }
    }

    val deviceLabel = remember {
        val brand = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        val model = Build.MODEL
        if (model.startsWith(brand, ignoreCase = true)) model else "$brand $model"
    }

    fun checkForUpdates(currentVersion: String, manual: Boolean = false) {
        if (checkingUpdate) return
        checkingUpdate = true
        scope.launch {
            val info = withContext(Dispatchers.IO) {
                AegisRootBridge.checkForGithubUpdate(currentVersion)
            }
            updateInfo = info
            checkingUpdate = false
            if (info.isUpdateAvailable) {
                AegisUpdateNotifier.dismissNotification(context)
                AegisUpdateNotifier.markNotifiedTag(context, info.latestTag)
                val skipped = prefs.getString("skipped_update_tag", "").orEmpty()
                if (manual || skipped != info.latestTag) {
                    updateFlashError = null
                    showUpdateDialog = true
                }
            } else if (manual) {
                snackbarHostState.showSnackbar(
                    if (info.errorMessage.isNotBlank()) info.errorMessage
                    else translateFormat("Aegis sudah versi terbaru (%s)", currentVersion)
                )
            }
        }
    }

    fun refreshAudit() {
        if (auditLoading) return
        auditLoading = true
        scope.launch {
            val report = withContext(Dispatchers.IO) {
                AegisRootBridge.runEnvironmentAudit()
            }
            auditReport = report
            auditLoading = false
        }
    }

    fun refreshVaultAndInspect(checkOnline: Boolean = false) {
        if (keyboxInspecting) return
        keyboxInspecting = true
        scope.launch {
            val (inspection, vault) = withContext(Dispatchers.IO) {
                AegisRootBridge.inspectActiveKeybox(checkOnline = checkOnline) to AegisRootBridge.listVaultKeyboxes()
            }
            keyboxInspection = inspection
            vaultItems = vault
            keyboxInspecting = false
        }
    }

    fun refreshAdGuard() {
        if (adGuardLoading) return
        adGuardLoading = true
        scope.launch {
            val st = withContext(Dispatchers.IO) {
                AegisRootBridge.loadAdGuardStatus()
            }
            adGuardStatus = st
            adGuardLoading = false
        }
    }

    fun refreshAll() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                AegisRootBridge.loadFullState(context)
            }
            uiState = loaded
            prefs.edit().putString("last_module_version", loaded.status.moduleVersion).apply()
            if (loaded.status.rootGranted) {
                refreshAudit()
                refreshVaultAndInspect(checkOnline = true)
                refreshAdGuard()
            }
            checkForUpdates(loaded.status.moduleVersion, manual = false)
        }
    }

    fun runTask(
        busyLabel: String? = null,
        optimisticState: AegisUiState? = null,
        block: suspend () -> ShellResult,
        onDone: ((ShellResult) -> Unit)? = null,
    ) {
        if (uiState.isBusy) return
        val label = busyLabel?.takeIf { it.isNotBlank() } ?: translateText("Memproses...")
        uiState = (optimisticState ?: uiState).copy(
            isBusy = true,
            busyMessage = label,
        )
        scope.launch {
            val result = withContext(Dispatchers.IO) { block() }
            val refreshed = withContext(Dispatchers.IO) { AegisRootBridge.loadFullState(context) }
            uiState = refreshed.copy(isBusy = false, busyMessage = null)
            onDone?.invoke(result)
        }
    }

    LaunchedEffect(Unit) {
        refreshAll()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            AegisUpdateNotifier.isEnabled(context) &&
            !AegisUpdateNotifier.hasNotificationPermission(context) &&
            !prefs.getBoolean("notif_perm_prompted", false)
        ) {
            prefs.edit().putBoolean("notif_perm_prompted", true).apply()
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            AegisUpdateNotifier.syncSchedule(context)
        }
    }

    LaunchedEffect(openUpdateRequested, uiState.isLoading) {
        if (openUpdateRequested && !uiState.isLoading) {
            onConsumeOpenUpdate()
            AegisUpdateNotifier.dismissNotification(context)
            val existing = updateInfo
            if (existing != null && existing.isUpdateAvailable) {
                updateFlashError = null
                showUpdateDialog = true
            } else {
                checkForUpdates(uiState.status.moduleVersion, manual = true)
            }
        }
    }

    val keyboxPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: "keybox.xml"
            runTask(
                busyLabel = translateText("Mengimpor keybox.xml..."),
                block = { AegisRootBridge.importKeyboxFromUri(context, uri, name) },
                onDone = { res ->
                    activeSheet = ActiveSheet.NONE
                    if (res.isSuccess) refreshVaultAndInspect(checkOnline = true)
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (res.isSuccess) translateFormat("Keybox manual diterapkan: %s", name)
                            else res.stderr.ifBlank { translateText("Gagal mengimpor keybox.xml") }
                        )
                    }
                }
            )
        }
    }

    val pifPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: "pif.prop"
            runTask(
                busyLabel = translateText("Mengimpor fingerprint..."),
                block = { AegisRootBridge.importPifFromUri(context, uri, name) },
                onDone = { res ->
                    activeSheet = ActiveSheet.NONE
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (res.isSuccess) translateFormat("Fingerprint diterapkan: %s", name)
                            else res.stdout.ifBlank { res.stderr }.ifBlank { translateText("Gagal mengimpor PIF") }
                        )
                    }
                }
            )
        }
    }

    val backupPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runTask(
                busyLabel = translateText("Memulihkan cadangan Aegis..."),
                block = { AegisRootBridge.restoreBackupFromUri(context, uri) },
                onDone = { res ->
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (res.isSuccess) translateText("Cadangan berhasil dipulihkan")
                            else res.stderr.ifBlank { translateText("Gagal memulihkan cadangan") }
                        )
                    }
                }
            )
        }
    }

    val vaultImportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: "keybox.xml"
            runTask(
                busyLabel = translateText("Menyimpan ke Keybox Vault..."),
                block = { AegisRootBridge.importKeyboxToVaultFromUri(context, uri, name) },
                onDone = { res ->
                    refreshVaultAndInspect(checkOnline = false)
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (res.isSuccess) translateFormat("Tersimpan di Vault: %s", res.stdout.ifBlank { name })
                            else res.stderr.ifBlank { translateText("Gagal menyimpan ke Vault") }
                        )
                    }
                }
            )
        }
    }

    Scaffold(
        containerColor = colors.canvas,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
        bottomBar = {
            FloatingCapsuleNav(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 14.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top Header with Custom Layered 'A' Emblem
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(Color(0xFF0B1221))
                                .border(1.dp, Color(0x3338BDF8), RoundedCornerShape(13.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            AegisBrandMark(modifier = Modifier.size(30.dp))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Aegis",
                                color = colors.textPrimary,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val rootInactiveLabel = uiText("Root belum aktif")
                            val moduleMissingLabel = uiText("Modul belum terpasang")
                            val subInfo = buildString {
                                append(deviceLabel)
                                if (!uiState.isLoading) {
                                    append(" · ")
                                    append(
                                        when {
                                            !uiState.status.rootGranted -> rootInactiveLabel
                                            !uiState.status.moduleInstalled -> moduleMissingLabel
                                            else -> uiState.status.moduleVersion
                                        }
                                    )
                                }
                            }
                            Text(
                                text = subInfo,
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (uiState.isBusy || uiState.isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(20.dp)
                                    .padding(end = 4.dp),
                                strokeWidth = 2.dp,
                                color = colors.accent,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }

                        Surface(
                            onClick = { activeSheet = ActiveSheet.LANGUAGE },
                            shape = CircleShape,
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.borderSoft),
                            modifier = Modifier.height(40.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                LucideIcon(
                                    type = AegisIconType.GLOBE,
                                    tint = colors.accent,
                                    size = 16.dp,
                                )
                                Text(
                                    text = activeLanguageShortBadge(),
                                    color = colors.textPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Surface(
                            onClick = onToggleTheme,
                            shape = CircleShape,
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.borderSoft),
                            modifier = Modifier.size(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                LucideIcon(
                                    type = if (darkTheme) AegisIconType.SUN else AegisIconType.MOON,
                                    tint = colors.textPrimary,
                                    size = 18.dp,
                                )
                            }
                        }
                    }
                }
            }

            when (selectedTab) {
                0 -> {
                    // TAB 1: BERANDA (Integrity & Quick Controls)
                    item {
                        HeroIntegrityCard(
                            state = uiState,
                            keyboxInspection = keyboxInspection,
                            isInspectingKeybox = keyboxInspecting,
                            onClickKeyboxStatus = {
                                activeSheet = ActiveSheet.KEYBOX_VAULT
                                refreshVaultAndInspect(checkOnline = true)
                            },
                            onSyncNow = {
                                runTask(
                                    busyLabel = translateText("Menyinkronkan Keybox & PIF..."),
                                    block = { AegisRootBridge.syncKeyboxAndFingerprint() },
                                    onDone = { res ->
                                        refreshVaultAndInspect(checkOnline = true)
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                if (res.isSuccess) translateText("Sinkronisasi Keybox & PIF selesai")
                                                else translateText("Sinkronisasi selesai dengan peringatan")
                                            )
                                        }
                                    }
                                )
                            },
                            onRunAction = {
                                runTask(
                                    busyLabel = translateText("Menjalankan aksi modul..."),
                                    block = { AegisRootBridge.runModuleAction() },
                                    onDone = { res ->
                                        refreshVaultAndInspect(checkOnline = true)
                                        val output = res.stdout.ifBlank { res.stderr }.ifBlank { translateText("Aksi selesai.") }
                                        uiState = uiState.copy(actionOutput = output)
                                        activeSheet = ActiveSheet.ACTION_LOG
                                    }
                                )
                            },
                        )
                    }

                    item { SectionHeader(title = uiText("AUTOMASI")) }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AutomationTile(
                                    modifier = Modifier.weight(1f),
                                    icon = AegisIconType.REFRESH,
                                    iconBg = colors.accentSoft,
                                    iconTint = colors.accent,
                                    title = "Fingerprint",
                                    subtitle = if (uiState.config.customPif) {
                                        uiText("Mode manual aktif")
                                    } else {
                                        uiText("Pembaruan otomatis Canary")
                                    },
                                    checked = uiState.config.autoFp && !uiState.config.customPif,
                                    onToggle = {
                                        val next = !(uiState.config.autoFp && !uiState.config.customPif)
                                        val nextCfg = if (next) {
                                            uiState.config.copy(autoFp = true, customPif = false)
                                        } else {
                                            uiState.config.copy(autoFp = false)
                                        }
                                        runTask(
                                            busyLabel = if (next) {
                                                translateText("Mengambil fingerprint otomatis...")
                                            } else {
                                                translateText("Menerapkan pengaturan...")
                                            },
                                            optimisticState = uiState.copy(config = nextCfg),
                                            block = {
                                                if (next) AegisRootBridge.switchToAutoFingerprint()
                                                else AegisRootBridge.setConfigValue("auto_fp", "0")
                                            }
                                        )
                                    }
                                )

                                AutomationTile(
                                    modifier = Modifier.weight(1f),
                                    icon = AegisIconType.KEY,
                                    iconBg = colors.cyanSoft,
                                    iconTint = colors.cyan,
                                    title = "Keybox",
                                    subtitle = if (uiState.config.customKeybox) {
                                        uiText("Keybox manual aktif")
                                    } else {
                                        uiText("Pembaruan otomatis")
                                    },
                                    checked = uiState.config.autoKeybox && !uiState.config.customKeybox,
                                    onToggle = {
                                        val next = !(uiState.config.autoKeybox && !uiState.config.customKeybox)
                                        val nextCfg = if (next) {
                                            uiState.config.copy(autoKeybox = true, customKeybox = false)
                                        } else {
                                            uiState.config.copy(autoKeybox = false)
                                        }
                                        runTask(
                                            busyLabel = if (next) {
                                                translateText("Menyinkronkan keybox otomatis...")
                                            } else {
                                                translateText("Menerapkan pengaturan...")
                                            },
                                            optimisticState = uiState.copy(config = nextCfg),
                                            block = {
                                                if (next) AegisRootBridge.switchToAutoKeybox(uiState.config.keyboxUrl)
                                                else AegisRootBridge.setConfigValue("auto_keybox", "0")
                                            },
                                            onDone = { res ->
                                                if (next) {
                                                    refreshVaultAndInspect(checkOnline = true)
                                                    scope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            if (res.isSuccess) translateText("Keybox otomatis disinkronkan")
                                                            else res.stderr.ifBlank { translateText("Gagal menyinkronkan keybox dari Gist") }
                                                        )
                                                    }
                                                }
                                            }
                                        )
                                    }
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AutomationTile(
                                    modifier = Modifier.weight(1f),
                                    icon = AegisIconType.SHIELD,
                                    iconBg = colors.okSoft,
                                    iconTint = colors.okText,
                                    title = uiText("Blokir ROM"),
                                    subtitle = uiText("Redam spoof ROM"),
                                    checked = uiState.config.romSpoofBlock,
                                    onToggle = {
                                        val next = !uiState.config.romSpoofBlock
                                        runTask(
                                            busyLabel = translateText("Menerapkan pengaturan..."),
                                            optimisticState = uiState.copy(config = uiState.config.copy(romSpoofBlock = next)),
                                            block = { AegisRootBridge.setConfigValue("rom_spoof_block", if (next) "1" else "0") }
                                        )
                                    }
                                )

                                AutomationTile(
                                    modifier = Modifier.weight(1f),
                                    icon = AegisIconType.CLEAN,
                                    iconBg = colors.warnSoft,
                                    iconTint = colors.warnText,
                                    title = uiText("Penjaga Logcat"),
                                    subtitle = uiText("Sembunyikan tag log"),
                                    checked = uiState.config.logcatCleanup,
                                    onToggle = {
                                        val next = !uiState.config.logcatCleanup
                                        runTask(
                                            busyLabel = translateText("Menerapkan pengaturan..."),
                                            optimisticState = uiState.copy(config = uiState.config.copy(logcatCleanup = next)),
                                            block = { AegisRootBridge.setConfigValue("logcat_cleanup", if (next) "1" else "0") }
                                        )
                                    }
                                )
                            }
                        }
                    }

                    item { SectionHeader(title = uiText("RINGKASAN PERISAI")) }

                    item {
                        GroupedCard {
                            val activeCount = uiState.targetApps.count { it.enabled }
                            val resolvedCount = if (activeCount > 0) activeCount else uiState.status.targetCount
                            SettingListRow(
                                icon = AegisIconType.GRID,
                                iconBg = colors.cyanSoft,
                                iconTint = colors.cyan,
                                title = uiText("Aplikasi target"),
                                subtitle = uiText("Kelola daftar aplikasi target & isolasi"),
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        PillTag(text = uiFormat("%d aplikasi", resolvedCount), isPositive = true)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LucideIcon(
                                            type = AegisIconType.CHEVRON_RIGHT,
                                            tint = colors.textSecondary,
                                            size = 16.dp,
                                        )
                                    }
                                },
                                onClick = { selectedTab = 1 }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            SettingListRow(
                                icon = AegisIconType.LOCK,
                                iconBg = if (auditReport.issueCount == 0 && auditReport.checks.isNotEmpty()) colors.okSoft else colors.warnSoft,
                                iconTint = if (auditReport.issueCount == 0 && auditReport.checks.isNotEmpty()) colors.okText else colors.warnText,
                                title = "Environment & Leak Auditor",
                                subtitle = when {
                                    auditLoading -> uiText("Memindai lingkungan perangkat...")
                                    auditReport.checks.isEmpty() -> uiText("Keybox Vault, audit SELinux, keystore2 & recovery")
                                    auditReport.issueCount == 0 -> uiText("Semua pemeriksaan lulus · lingkungan aman")
                                    else -> uiFormat("%d celah terdeteksi · ketuk untuk rincian", auditReport.issueCount)
                                },
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (auditReport.checks.isNotEmpty()) {
                                            PillTag(
                                                text = if (auditReport.issueCount == 0) uiText("Aman") else uiFormat("%d celah", auditReport.issueCount),
                                                isPositive = auditReport.issueCount == 0,
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        LucideIcon(
                                            type = AegisIconType.CHEVRON_RIGHT,
                                            tint = colors.textSecondary,
                                            size = 16.dp,
                                        )
                                    }
                                },
                                onClick = { selectedTab = 2 }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            val adGuardQuickSubtitle = when {
                                adGuardStatus.hostsEnabled && adGuardStatus.blockedDomains > 0 ->
                                    uiFormat("Hosts aktif · %,d domain diblokir", adGuardStatus.blockedDomains)
                                adGuardStatus.privateDnsMode == "hostname" && adGuardStatus.privateDnsHost.isNotBlank() ->
                                    "Private DNS: ${adGuardStatus.privateDnsHost}"
                                else -> uiText("Systemless hosts & Private DNS")
                            }
                            SettingListRow(
                                icon = AegisIconType.GLOBE,
                                iconBg = if (adGuardStatus.hostsEnabled) colors.okSoft else colors.cyanSoft,
                                iconTint = if (adGuardStatus.hostsEnabled) colors.okText else colors.cyan,
                                title = "Ad & Tracker Guard",
                                subtitle = adGuardQuickSubtitle,
                                trailing = {
                                    CapsuleSwitch(
                                        checked = adGuardStatus.hostsEnabled,
                                        onCheckedChange = { enable ->
                                            runTask(
                                                busyLabel = if (enable) translateText("Mengaktifkan Ad Guard hosts...") else translateText("Menonaktifkan Ad Guard hosts..."),
                                                block = { AegisRootBridge.setAdGuardHostsEnabled(enable, adGuardStatus.hostsUrl) },
                                                onDone = { res ->
                                                    refreshAdGuard()
                                                    scope.launch {
                                                        snackbarHostState.showSnackbar(
                                                            if (res.isSuccess) {
                                                                if (enable) translateText("Ad Guard hosts aktif") else translateText("Ad Guard hosts dinonaktifkan")
                                                            } else {
                                                                res.stderr.ifBlank { translateText("Gagal mengubah status Ad Guard") }
                                                            }
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    )
                                },
                                onClick = {
                                    activeSheet = ActiveSheet.AD_GUARD
                                    refreshAdGuard()
                                }
                            )
                        }
                    }
                }

                1 -> {
                    // TAB 2: APLIKASI (Target TrickyStore & DenyList)
                    item { SectionHeader(title = uiText("PENARGETAN & ISOLASI")) }

                    item {
                        GroupedCard {
                            val toggleAutoTarget = {
                                val next = !uiState.config.autoTarget
                                runTask(
                                    busyLabel = translateText("Memperbarui daftar target..."),
                                    optimisticState = uiState.copy(config = uiState.config.copy(autoTarget = next)),
                                    block = {
                                        AegisRootBridge.setConfigValue("auto_target", if (next) "1" else "0")
                                        AegisRootBridge.runRoot("sh /data/adb/modules/tricky_store/build_target_txt.sh /data/adb/tricky_store/target.txt")
                                    }
                                )
                            }
                            SettingListRow(
                                icon = AegisIconType.TARGET,
                                iconBg = colors.cyanSoft,
                                iconTint = colors.cyan,
                                title = uiText("Penargetan otomatis"),
                                subtitle = if (uiState.status.denyListAvailable) {
                                    uiFormat("Target otomatis · DenyList aktif (%d app)", uiState.status.denyListCount)
                                } else {
                                    uiText("Masukkan aplikasi baru otomatis · ketuk app untuk atur mode")
                                },
                                trailing = {
                                    CapsuleSwitch(
                                        checked = uiState.config.autoTarget,
                                        onCheckedChange = { toggleAutoTarget() }
                                    )
                                },
                                onClick = toggleAutoTarget
                            )
                        }
                    }

                    item {
                        OutlinedTextField(
                            value = appSearchQuery,
                            onValueChange = { appSearchQuery = it },
                            placeholder = { Text(uiText("Cari nama aplikasi atau package..."), fontSize = 12.5.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    item {
                        val filters = listOf(
                            0 to uiText("Semua"),
                            1 to uiText("Aktif"),
                            2 to "DenyList",
                            3 to "Google",
                            4 to uiText("Sistem"),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            filters.forEach { (idx, label) ->
                                val active = appFilterMode == idx
                                Surface(
                                    onClick = { appFilterMode = idx },
                                    shape = CircleShape,
                                    color = if (active) colors.accent else colors.surfaceCard,
                                    border = BorderStroke(1.dp, if (active) colors.accent else colors.borderSoft),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (active) Color.White else colors.textSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }

                    val filteredApps = uiState.targetApps.filter { item ->
                        val matchesQuery = appSearchQuery.isBlank() ||
                            item.appName.contains(appSearchQuery, ignoreCase = true) ||
                            item.packageName.contains(appSearchQuery, ignoreCase = true)
                        val matchesFilter = when (appFilterMode) {
                            1 -> item.enabled
                            2 -> item.inDenyList
                            3 -> item.packageName.startsWith("com.google.") || item.packageName == "com.android.vending"
                            4 -> item.isSystemApp || item.isForcedCore
                            else -> true
                        }
                        matchesQuery && matchesFilter
                    }

                    items(filteredApps, key = { it.packageName }) { item ->
                        Surface(
                            onClick = {
                                selectedAppForSheet = item
                                activeSheet = ActiveSheet.APP_ISOLATION
                            },
                            shape = RoundedCornerShape(18.dp),
                            color = if (item.enabled) colors.surfaceCard else colors.subtle,
                            border = BorderStroke(
                                1.dp,
                                if (item.enabled) colors.accent.copy(alpha = 0.35f) else colors.borderSoft
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = item.appName,
                                            color = colors.textPrimary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (item.isForcedCore) {
                                            PillTag(text = "Core !", isPositive = true)
                                        } else if (item.enabled && item.mode != "auto") {
                                            PillTag(
                                                text = if (item.mode == "gen") "Gen !" else "Hack ?",
                                                isPositive = false,
                                            )
                                        }
                                        if (item.inDenyList) {
                                            PillTag(text = "Deny", isPositive = true)
                                        }
                                    }
                                    Text(
                                        text = item.packageName,
                                        color = colors.textSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                CapsuleSwitch(
                                    checked = item.enabled,
                                    onCheckedChange = { nextEnabled ->
                                        if (!item.isForcedCore) {
                                            val optimisticApps = uiState.targetApps.map {
                                                if (it.packageName == item.packageName) it.copy(enabled = nextEnabled) else it
                                            }
                                            runTask(
                                                busyLabel = translateText("Memperbarui daftar target..."),
                                                optimisticState = uiState.copy(targetApps = optimisticApps),
                                                block = {
                                                    AegisRootBridge.toggleTargetApp(
                                                        pkg = item.packageName,
                                                        enable = nextEnabled,
                                                        isSystemApp = item.isSystemApp,
                                                    )
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                2 -> {
                    // TAB 3: PERISAI (Keybox, Environment Auditor, Ad Guard)
                    item { SectionHeader(title = uiText("KEYBOX")) }

                    item {
                        GroupedCard {
                            SettingListRow(
                                icon = AegisIconType.STAR,
                                iconBg = colors.warnSoft,
                                iconTint = colors.warnText,
                                title = uiText("Keybox sendiri"),
                                subtitle = if (uiState.config.customKeybox) {
                                    val name = uiState.status.keyboxName.ifBlank { "keybox.xml" }
                                    uiFormat("Manual aktif: %s (ketuk untuk ubah/impor)", name)
                                } else {
                                    uiText("Otomatis aktif · ketuk untuk input manual")
                                },
                                trailing = {
                                    CapsuleSwitch(
                                        checked = uiState.config.customKeybox,
                                        onCheckedChange = { wantCustom ->
                                            if (wantCustom) {
                                                activeSheet = ActiveSheet.KEYBOX
                                            } else {
                                                val nextCfg = uiState.config.copy(customKeybox = false, autoKeybox = true)
                                                runTask(
                                                    busyLabel = translateText("Menyinkronkan keybox otomatis..."),
                                                    optimisticState = uiState.copy(config = nextCfg),
                                                    block = { AegisRootBridge.switchToAutoKeybox(uiState.config.keyboxUrl) },
                                                    onDone = { res ->
                                                        refreshVaultAndInspect(checkOnline = true)
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(
                                                                if (res.isSuccess) translateText("Mode Keybox Otomatis diaktifkan")
                                                                else res.stderr.ifBlank { translateText("Gagal menyinkronkan keybox dari Gist") }
                                                            )
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    )
                                },
                                onClick = { activeSheet = ActiveSheet.KEYBOX }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            val kbStateTag = when (keyboxInspection.revocationState) {
                                KeyboxRevocationState.VALID -> "Valid"
                                KeyboxRevocationState.REVOKED -> "Revoked"
                                KeyboxRevocationState.EXPIRED -> "Expired"
                                KeyboxRevocationState.INVALID -> "Invalid"
                                KeyboxRevocationState.ERROR -> "Error"
                                KeyboxRevocationState.UNKNOWN ->
                                    if (vaultItems.isNotEmpty()) uiFormat("%d profil", vaultItems.size) else uiText("Cek")
                            }
                            SettingListRow(
                                icon = AegisIconType.KEY,
                                iconBg = colors.accentSoft,
                                iconTint = colors.accent,
                                title = "Keybox Vault & Revocation",
                                subtitle = keyboxInspection.statusMessage.ifBlank {
                                    uiText("Cek revokasi sertifikat Google & kelola profil keybox")
                                },
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        PillTag(
                                            text = kbStateTag,
                                            isPositive = keyboxInspection.revocationState == KeyboxRevocationState.VALID,
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LucideIcon(
                                            type = AegisIconType.CHEVRON_RIGHT,
                                            tint = colors.textSecondary,
                                            size = 16.dp,
                                        )
                                    }
                                },
                                onClick = {
                                    activeSheet = ActiveSheet.KEYBOX_VAULT
                                    refreshVaultAndInspect(checkOnline = true)
                                }
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            SectionHeader(title = "ENVIRONMENT & LEAK AUDITOR")
                            Surface(
                                onClick = { refreshAudit() },
                                shape = CircleShape,
                                color = colors.accentSoft,
                                border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.25f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    LucideIcon(
                                        type = AegisIconType.REFRESH,
                                        tint = colors.accent,
                                        size = 13.dp,
                                    )
                                    Text(
                                        text = if (auditLoading) uiText("Memindai...") else uiText("Pindai Ulang"),
                                        color = colors.accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    item {
                        GroupedCard {
                            if (auditReport.checks.isEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (auditLoading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.accent,
                                        )
                                    }
                                    Text(
                                        text = if (auditLoading) uiText("Memindai lingkungan perangkat...") else uiText("Ketuk Pindai Ulang untuk memulai audit."),
                                        color = colors.textSecondary,
                                        fontSize = 12.5.sp,
                                    )
                                }
                            } else {
                                auditReport.checks.forEachIndexed { idx, check ->
                                    val (badgeBg, badgeText, badgeLabel) = when (check.severity) {
                                        AuditSeverity.OK -> Triple(colors.okSoft, colors.okText, "OK")
                                        AuditSeverity.WARN -> Triple(colors.warnSoft, colors.warnText, "WARN")
                                        AuditSeverity.CRITICAL -> Triple(colors.dangerSoft, colors.dangerText, uiText("KRITIS"))
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = check.title,
                                                color = colors.textPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = check.detail,
                                                color = colors.textSecondary,
                                                fontSize = 11.5.sp,
                                                modifier = Modifier.padding(top = 2.dp),
                                            )
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = badgeBg,
                                        ) {
                                            Text(
                                                text = badgeLabel,
                                                color = badgeText,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                    if (idx < auditReport.checks.lastIndex) {
                                        HorizontalDivider(color = colors.borderSoft)
                                    }
                                }
                            }
                        }
                    }

                    item { SectionHeader(title = uiText("PRIVASI JARINGAN")) }

                    item {
                        GroupedCard {
                            val adGuardSubtitle = when {
                                adGuardStatus.hostsEnabled && adGuardStatus.blockedDomains > 0 ->
                                    uiFormat("Hosts aktif (%,d domain) · DNS: %s", adGuardStatus.blockedDomains, adGuardStatus.privateDnsHost.ifBlank { adGuardStatus.privateDnsMode })
                                adGuardStatus.privateDnsMode == "hostname" && adGuardStatus.privateDnsHost.isNotBlank() ->
                                    "Private DNS: ${adGuardStatus.privateDnsHost}"
                                else -> uiText("Systemless hosts GitHub & sakelar cepat Private DNS")
                            }
                            SettingListRow(
                                icon = AegisIconType.GLOBE,
                                iconBg = if (adGuardStatus.hostsEnabled) colors.okSoft else colors.cyanSoft,
                                iconTint = if (adGuardStatus.hostsEnabled) colors.okText else colors.cyan,
                                title = "Ad & Tracker Guard",
                                subtitle = adGuardSubtitle,
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        PillTag(
                                            text = if (adGuardStatus.hostsEnabled) uiText("Aktif") else uiText("Mati"),
                                            isPositive = adGuardStatus.hostsEnabled,
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LucideIcon(
                                            type = AegisIconType.CHEVRON_RIGHT,
                                            tint = colors.textSecondary,
                                            size = 16.dp,
                                        )
                                    }
                                },
                                onClick = {
                                    activeSheet = ActiveSheet.AD_GUARD
                                    refreshAdGuard()
                                }
                            )
                        }
                    }
                }

                else -> {
                    // TAB 4: SETELAN (Fingerprint, Spoof, ROM, Backup/Restore, System)
                    item { SectionHeader(title = uiText("SUMBER FINGERPRINT")) }

                    item {
                        GroupedCard {
                            SettingListRow(
                                icon = AegisIconType.UPLOAD,
                                iconBg = colors.accentSoft,
                                iconTint = colors.accent,
                                title = uiText("Impor fingerprint"),
                                subtitle = if (uiState.config.customPif) {
                                    val loaded = uiState.status.pifName.ifBlank { "custom.pif.prop" }
                                    val mdl = uiState.status.pifModel
                                    if (mdl.isNotBlank()) {
                                        uiFormat("Aktif: %1\$s (%2\$s)", loaded, mdl)
                                    } else {
                                        uiFormat("Aktif: %s", loaded)
                                    }
                                } else {
                                    uiText("Input manual berkas atau teks pif.json / pif.prop")
                                },
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (uiState.config.customPif) {
                                            PillTag(text = uiText("Manual"), isPositive = true)
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        LucideIcon(
                                            type = AegisIconType.CHEVRON_RIGHT,
                                            tint = colors.textSecondary,
                                            size = 16.dp,
                                        )
                                    }
                                },
                                onClick = { activeSheet = ActiveSheet.IMPORT_PIF }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            SettingListRow(
                                icon = AegisIconType.SPARKLES,
                                iconBg = colors.cyanSoft,
                                iconTint = colors.cyan,
                                title = uiText("Fingerprint beta"),
                                subtitle = uiText("Pilih kandidat Pixel Canary uji coba"),
                                trailing = {
                                    LucideIcon(
                                        type = AegisIconType.CHEVRON_RIGHT,
                                        tint = colors.textSecondary,
                                        size = 16.dp,
                                    )
                                },
                                onClick = {
                                    activeSheet = ActiveSheet.BETA_PIF
                                    betaLoading = true
                                    scope.launch {
                                        val cached = withContext(Dispatchers.IO) {
                                            AegisRootBridge.loadCachedBetaDevices()
                                        }
                                        betaCache = cached
                                        betaLoading = false
                                    }
                                }
                            )
                        }
                    }

                    item { SectionHeader(title = uiText("VARIABEL SPOOF")) }

                    item {
                        val spoofItems = listOf(
                            Triple("spoofBuild", "spoofBuild", uiState.spoofFlags.spoofBuild),
                            Triple("spoofProps", "spoofProps", uiState.spoofFlags.spoofProps),
                            Triple("spoofProvider", "spoofProvider", uiState.spoofFlags.spoofProvider),
                            Triple("spoofVendingFinger", "spoofVendingFinger", uiState.spoofFlags.spoofVendingFinger),
                            Triple("spoofSignature", "spoofSignature", uiState.spoofFlags.spoofSignature),
                            Triple("spoofVendingSdk", "spoofVendingSdk", uiState.spoofFlags.spoofVendingSdk),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            spoofItems.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    pair.forEach { (key, label, active) ->
                                        val next = !active
                                        val optimisticSpoof = when (key) {
                                            "spoofBuild" -> uiState.spoofFlags.copy(spoofBuild = next)
                                            "spoofProps" -> uiState.spoofFlags.copy(spoofProps = next)
                                            "spoofProvider" -> uiState.spoofFlags.copy(spoofProvider = next)
                                            "spoofVendingFinger" -> uiState.spoofFlags.copy(spoofVendingFinger = next)
                                            "spoofSignature" -> uiState.spoofFlags.copy(spoofSignature = next)
                                            "spoofVendingSdk" -> uiState.spoofFlags.copy(spoofVendingSdk = next)
                                            else -> uiState.spoofFlags
                                        }
                                        SpoofPillChip(
                                            modifier = Modifier.weight(1f),
                                            label = label,
                                            active = active,
                                            onToggle = {
                                                runTask(
                                                    busyLabel = translateText("Menerapkan variabel spoof..."),
                                                    optimisticState = uiState.copy(spoofFlags = optimisticSpoof),
                                                    block = { AegisRootBridge.setSpoofFlag(key, next) }
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item { SectionHeader(title = uiText("ROM & PATCH")) }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RomTile(
                                modifier = Modifier.weight(1f),
                                icon = AegisIconType.BAN,
                                iconBg = colors.dangerSoft,
                                iconTint = colors.dangerText,
                                title = uiText("Blokir spoof ROM"),
                                subtitle = uiText("Redam spoof bawaan ROM"),
                                active = uiState.config.romSpoofBlock,
                                onClick = {
                                    val next = !uiState.config.romSpoofBlock
                                    runTask(
                                        busyLabel = translateText("Menerapkan pengaturan..."),
                                        optimisticState = uiState.copy(config = uiState.config.copy(romSpoofBlock = next)),
                                        block = { AegisRootBridge.setConfigValue("rom_spoof_block", if (next) "1" else "0") }
                                    )
                                }
                            )

                            RomTile(
                                modifier = Modifier.weight(1f),
                                icon = AegisIconType.EYE_OFF,
                                iconBg = colors.warnSoft,
                                iconTint = colors.warnText,
                                title = uiText("Sembunyikan ROM"),
                                subtitle = uiText("Samarkan marker ROM"),
                                active = uiState.config.hideRomMarkers,
                                onClick = {
                                    val next = !uiState.config.hideRomMarkers
                                    runTask(
                                        busyLabel = translateText("Menerapkan pengaturan..."),
                                        optimisticState = uiState.copy(config = uiState.config.copy(hideRomMarkers = next)),
                                        block = { AegisRootBridge.setConfigValue("hide_rom_markers", if (next) "1" else "0") }
                                    )
                                }
                            )
                        }
                    }

                    item { SectionHeader(title = uiText("CADANGAN & PEMULIHAN")) }

                    item {
                        GroupedCard {
                            SettingListRow(
                                icon = AegisIconType.ARCHIVE,
                                iconBg = colors.okSoft,
                                iconTint = colors.okText,
                                title = uiText("Ekspor cadangan"),
                                subtitle = uiText("Simpan config, spoof, target, PIF & keybox ke Download"),
                                trailing = {
                                    LucideIcon(
                                        type = AegisIconType.CHEVRON_RIGHT,
                                        tint = colors.textSecondary,
                                        size = 16.dp,
                                    )
                                },
                                onClick = {
                                    runTask(
                                        busyLabel = translateText("Membuat arsip cadangan..."),
                                        block = { AegisRootBridge.exportBackup() },
                                        onDone = { res ->
                                            val outPath = res.stdout.lines().lastOrNull().orEmpty()
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    if (res.isSuccess && outPath.isNotBlank()) {
                                                        translateFormat("Cadangan disimpan: %s", outPath)
                                                    } else {
                                                        res.stderr.ifBlank { translateText("Gagal membuat cadangan") }
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            SettingListRow(
                                icon = AegisIconType.UPLOAD,
                                iconBg = colors.accentSoft,
                                iconTint = colors.accent,
                                title = uiText("Pulihkan cadangan"),
                                subtitle = uiText("Impor berkas .tar.gz cadangan Aegis"),
                                trailing = {
                                    LucideIcon(
                                        type = AegisIconType.CHEVRON_RIGHT,
                                        tint = colors.textSecondary,
                                        size = 16.dp,
                                    )
                                },
                                onClick = {
                                    backupPicker.launch(arrayOf("application/gzip", "application/x-gzip", "application/x-tar", "*/*"))
                                }
                            )
                        }
                    }

                    item { SectionHeader(title = uiText("PENGATURAN")) }

                    item {
                        GroupedCard {
                            SettingListRow(
                                icon = AegisIconType.CLOCK,
                                iconBg = colors.accentSoft,
                                iconTint = colors.accent,
                                title = uiText("Interval"),
                                subtitle = uiText("Frekuensi penyegaran otomatis"),
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        PillTag(
                                            text = formatIntervalLabel(uiState.config.intervalSec),
                                            isPositive = false,
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LucideIcon(
                                            type = AegisIconType.CHEVRON_RIGHT,
                                            tint = colors.textSecondary,
                                            size = 16.dp,
                                        )
                                    }
                                },
                                onClick = { activeSheet = ActiveSheet.INTERVAL }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            SettingListRow(
                                icon = AegisIconType.DOWNLOAD,
                                iconBg = colors.okSoft,
                                iconTint = colors.okText,
                                title = uiText("Kumpulkan log"),
                                subtitle = uiText("Simpan log diagnostik perangkat"),
                                trailing = {
                                    LucideIcon(
                                        type = AegisIconType.CHEVRON_RIGHT,
                                        tint = colors.textSecondary,
                                        size = 16.dp,
                                    )
                                },
                                onClick = {
                                    runTask(
                                        busyLabel = translateText("Mengumpulkan log diagnostik..."),
                                        block = { AegisRootBridge.collectLogs() },
                                        onDone = { res ->
                                            val path = res.stdout.lines().lastOrNull().orEmpty()
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    if (res.isSuccess && path.isNotBlank()) {
                                                        translateFormat("Log disimpan: %s", path)
                                                    } else {
                                                        translateText("Gagal mengumpulkan log")
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            val activeTag = currentAppLanguageTag()
                            val activeLanguageName = SUPPORTED_APP_LANGUAGES
                                .firstOrNull { it.tag == activeTag }
                                ?.nativeName
                                ?: stringResource(R.string.language_system_default)

                            SettingListRow(
                                icon = AegisIconType.GLOBE,
                                iconBg = colors.accentSoft,
                                iconTint = colors.accent,
                                title = uiText("Bahasa aplikasi"),
                                subtitle = uiText("Pilih bahasa tampilan aplikasi"),
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        PillTag(
                                            text = activeLanguageName,
                                            isPositive = false,
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LucideIcon(
                                            type = AegisIconType.CHEVRON_RIGHT,
                                            tint = colors.textSecondary,
                                            size = 16.dp,
                                        )
                                    }
                                },
                                onClick = { activeSheet = ActiveSheet.LANGUAGE }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            val hasNewUpdate = updateInfo?.isUpdateAvailable == true
                            SettingListRow(
                                icon = AegisIconType.REFRESH,
                                iconBg = if (hasNewUpdate) colors.okSoft else colors.accentSoft,
                                iconTint = if (hasNewUpdate) colors.okText else colors.accent,
                                title = uiText("Periksa pembaruan"),
                                subtitle = when {
                                    checkingUpdate -> uiText("Memeriksa rilis terbaru di GitHub...")
                                    hasNewUpdate -> uiFormat("Tersedia: %s · ketuk untuk perbarui", updateInfo?.latestTag.orEmpty())
                                    else -> uiFormat("Versi terpasang: %s", uiState.status.moduleVersion)
                                },
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (checkingUpdate) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = colors.accent,
                                            )
                                        } else if (hasNewUpdate) {
                                            PillTag(text = updateInfo?.latestTag.orEmpty(), isPositive = true)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            LucideIcon(
                                                type = AegisIconType.CHEVRON_RIGHT,
                                                tint = colors.textSecondary,
                                                size = 16.dp,
                                            )
                                        } else {
                                            LucideIcon(
                                                type = AegisIconType.CHEVRON_RIGHT,
                                                tint = colors.textSecondary,
                                                size = 16.dp,
                                            )
                                        }
                                    }
                                },
                                onClick = {
                                    if (hasNewUpdate && updateInfo != null) {
                                        updateFlashError = null
                                        showUpdateDialog = true
                                    } else {
                                        checkForUpdates(uiState.status.moduleVersion, manual = true)
                                    }
                                }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            val toggleUpdateNotif = { next: Boolean ->
                                if (next) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !AegisUpdateNotifier.hasNotificationPermission(context)
                                    ) {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        AegisUpdateNotifier.setEnabled(context, true)
                                        updateNotifEnabled = true
                                        scope.launch {
                                            snackbarHostState.showSnackbar(translateText("Notifikasi pembaruan diaktifkan"))
                                        }
                                    }
                                } else {
                                    AegisUpdateNotifier.setEnabled(context, false)
                                    updateNotifEnabled = false
                                    scope.launch {
                                        snackbarHostState.showSnackbar(translateText("Notifikasi pembaruan dinonaktifkan"))
                                    }
                                }
                            }
                            SettingListRow(
                                icon = AegisIconType.BELL,
                                iconBg = if (updateNotifEnabled) colors.okSoft else colors.accentSoft,
                                iconTint = if (updateNotifEnabled) colors.okText else colors.accent,
                                title = uiText("Notifikasi pembaruan"),
                                subtitle = uiText("Cek berkala tiap 6 jam & beri tahu saat ada rilis baru"),
                                trailing = {
                                    CapsuleSwitch(
                                        checked = updateNotifEnabled,
                                        onCheckedChange = { toggleUpdateNotif(it) }
                                    )
                                },
                                onClick = { toggleUpdateNotif(!updateNotifEnabled) }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            SettingListRow(
                                icon = AegisIconType.COFFEE,
                                iconBg = colors.warnSoft,
                                iconTint = colors.warnText,
                                title = uiText("Dukung di Ko-fi"),
                                subtitle = uiText("Traktir kopi untuk mendukung pengembangan Aegis"),
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        PillTag(text = "Ko-fi", isPositive = false)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        LucideIcon(
                                            type = AegisIconType.CHEVRON_RIGHT,
                                            tint = colors.textSecondary,
                                            size = 16.dp,
                                        )
                                    }
                                },
                                onClick = {
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://ko-fi.com/noxbitsstudio"))
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar("https://ko-fi.com/noxbitsstudio")
                                        }
                                    }
                                }
                            )

                            HorizontalDivider(color = colors.borderSoft)

                            SettingListRow(
                                icon = AegisIconType.INFO,
                                iconBg = colors.cyanSoft,
                                iconTint = colors.cyan,
                                title = uiText("Kredit & Lisensi"),
                                subtitle = uiText("Proyek upstream dan lisensi open-source"),
                                trailing = {
                                    LucideIcon(
                                        type = AegisIconType.CHEVRON_RIGHT,
                                        tint = colors.textSecondary,
                                        size = 16.dp,
                                    )
                                },
                                onClick = { activeSheet = ActiveSheet.CREDITS }
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = uiText("Reset pengaturan ke nilai awal"),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Surface(
                                onClick = {
                                    runTask(
                                        busyLabel = translateText("Mengembalikan ke pengaturan awal..."),
                                        block = { AegisRootBridge.resetToDefaults() },
                                        onDone = {
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    translateText("Pengaturan dikembalikan ke bawaan")
                                                )
                                            }
                                        }
                                    )
                                },
                                shape = CircleShape,
                                color = colors.dangerSoft,
                                border = BorderStroke(1.dp, colors.dangerText.copy(alpha = 0.25f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LucideIcon(
                                        type = AegisIconType.RESET,
                                        tint = colors.dangerText,
                                        size = 14.dp,
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = uiText("Kembalikan ke bawaan"),
                                        color = colors.dangerText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Bottom Sheets
    if (activeSheet != ActiveSheet.NONE) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { activeSheet = ActiveSheet.NONE },
            sheetState = sheetState,
            containerColor = colors.surfaceCard,
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        ) {
            when (activeSheet) {
                ActiveSheet.INTERVAL -> IntervalSheetContent(
                    currentSec = uiState.config.intervalSec,
                    onSelect = { sec ->
                        activeSheet = ActiveSheet.NONE
                        runTask(
                            busyLabel = translateText("Menyimpan interval..."),
                            block = { AegisRootBridge.setConfigValue("interval_sec", sec.toString()) },
                            onDone = {
                                scope.launch {
                                    val intervalText = formatIntervalLabelText(sec)
                                    snackbarHostState.showSnackbar(
                                        translateFormat("Interval diatur ke %s", intervalText)
                                    )
                                }
                            }
                        )
                    }
                )

                ActiveSheet.TARGETS -> TargetAppsSheetContent(
                    apps = uiState.targetApps,
                    onToggleApp = { item ->
                        val nextEnabled = !item.enabled
                        val optimisticApps = uiState.targetApps.map {
                            if (it.packageName == item.packageName) it.copy(enabled = nextEnabled) else it
                        }
                        runTask(
                            busyLabel = translateText("Memperbarui daftar target..."),
                            optimisticState = uiState.copy(targetApps = optimisticApps),
                            block = {
                                AegisRootBridge.toggleTargetApp(
                                    pkg = item.packageName,
                                    enable = nextEnabled,
                                    isSystemApp = item.isSystemApp,
                                )
                            }
                        )
                    }
                )

                ActiveSheet.APP_ISOLATION -> {
                    val liveApp = selectedAppForSheet?.let { sel ->
                        uiState.targetApps.firstOrNull { it.packageName == sel.packageName } ?: sel
                    }
                    if (liveApp != null) {
                        AppIsolationSheetContent(
                            app = liveApp,
                            denyListAvailable = uiState.status.denyListAvailable,
                            onSave = { enableTarget, mode, enableDenyList ->
                                activeSheet = ActiveSheet.NONE
                                val optimisticApps = uiState.targetApps.map {
                                    if (it.packageName == liveApp.packageName) {
                                        it.copy(
                                            enabled = if (liveApp.isForcedCore) true else enableTarget,
                                            mode = mode,
                                            inDenyList = enableDenyList ?: it.inDenyList,
                                        )
                                    } else {
                                        it
                                    }
                                }
                                runTask(
                                    busyLabel = translateFormat("Menyimpan isolasi %s...", liveApp.appName),
                                    optimisticState = uiState.copy(targetApps = optimisticApps),
                                    block = {
                                        AegisRootBridge.setAppIsolation(
                                            pkg = liveApp.packageName,
                                            enableTarget = if (liveApp.isForcedCore) true else enableTarget,
                                            mode = mode,
                                            enableDenyList = enableDenyList,
                                            isSystemApp = liveApp.isSystemApp,
                                        )
                                    },
                                    onDone = { res ->
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                if (res.isSuccess) translateFormat("Isolasi %s diperbarui", liveApp.appName)
                                                else res.stderr.ifBlank { translateText("Gagal memperbarui isolasi aplikasi") }
                                            )
                                        }
                                    }
                                )
                            }
                        )
                    }
                }

                ActiveSheet.AD_GUARD -> AdGuardSheetContent(
                    status = adGuardStatus,
                    isLoading = adGuardLoading,
                    onToggleHosts = { enable ->
                        runTask(
                            busyLabel = if (enable) translateText("Mengaktifkan Ad Guard hosts...") else translateText("Menonaktifkan Ad Guard hosts..."),
                            block = { AegisRootBridge.setAdGuardHostsEnabled(enable, adGuardStatus.hostsUrl) },
                            onDone = { res ->
                                refreshAdGuard()
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) {
                                            if (enable) translateText("Ad Guard hosts aktif") else translateText("Ad Guard hosts dinonaktifkan")
                                        } else {
                                            res.stderr.ifBlank { translateText("Gagal mengubah status Ad Guard") }
                                        }
                                    )
                                }
                            }
                        )
                    },
                    onUpdateHosts = { url ->
                        runTask(
                            busyLabel = translateText("Mengunduh daftar hosts..."),
                            block = { AegisRootBridge.updateAndEnableHosts(url) },
                            onDone = { res ->
                                refreshAdGuard()
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateFormat("Hosts diperbarui (%s domain diblokir)", res.stdout.ifBlank { "0" })
                                        else res.stderr.ifBlank { translateText("Gagal memperbarui daftar hosts") }
                                    )
                                }
                            }
                        )
                    },
                    onSetPrivateDns = { mode, host ->
                        runTask(
                            busyLabel = translateText("Menerapkan Private DNS..."),
                            block = { AegisRootBridge.setPrivateDns(mode, host) },
                            onDone = { res ->
                                refreshAdGuard()
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateText("Private DNS diperbarui")
                                        else res.stderr.ifBlank { translateText("Gagal mengubah Private DNS") }
                                    )
                                }
                            }
                        )
                    },
                )

                ActiveSheet.KEYBOX -> KeyboxSheetContent(
                    config = uiState.config,
                    status = uiState.status,
                    onPickXmlFile = {
                        keyboxPicker.launch(arrayOf("text/xml", "application/xml", "*/*"))
                    },
                    onApplyManualXml = { xmlText, name ->
                        runTask(
                            busyLabel = translateText("Mengimpor keybox.xml..."),
                            block = { AegisRootBridge.importManualKeyboxXml(context, xmlText, name) },
                            onDone = { res ->
                                if (res.isSuccess) {
                                    activeSheet = ActiveSheet.NONE
                                    refreshVaultAndInspect(checkOnline = true)
                                }
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateFormat("Keybox manual diterapkan: %s", name)
                                        else res.stderr.ifBlank { translateText("Gagal mengimpor keybox.xml") }
                                    )
                                }
                            }
                        )
                    },
                    onApplyAuto = { urlInput ->
                        val normalized = AegisRootBridge.normalizeKeyboxUrl(urlInput)
                        val nextCfg = uiState.config.copy(
                            customKeybox = false,
                            autoKeybox = true,
                            keyboxUrl = normalized,
                        )
                        activeSheet = ActiveSheet.NONE
                        runTask(
                            busyLabel = translateText("Menyinkronkan keybox otomatis..."),
                            optimisticState = uiState.copy(config = nextCfg),
                            block = { AegisRootBridge.switchToAutoKeybox(normalized) },
                            onDone = { res ->
                                refreshVaultAndInspect(checkOnline = true)
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateText("Mode Keybox Otomatis diaktifkan")
                                        else res.stderr.ifBlank { translateText("Gagal mengunduh keybox dari Gist") }
                                    )
                                }
                            }
                        )
                    }
                )

                ActiveSheet.KEYBOX_VAULT -> KeyboxVaultSheetContent(
                    inspection = keyboxInspection,
                    isInspecting = keyboxInspecting,
                    vaultItems = vaultItems,
                    onCheckRevocation = {
                        refreshVaultAndInspect(checkOnline = true)
                    },
                    onAutoFallback = {
                        runTask(
                            busyLabel = translateText("Mencari profil keybox valid di Vault..."),
                            block = { AegisRootBridge.fallbackToNextValidVaultKeybox() },
                            onDone = { res ->
                                refreshVaultAndInspect(checkOnline = true)
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateFormat("Berpindah ke keybox valid: %s", res.stdout)
                                        else res.stderr.ifBlank { translateText("Auto-fallback gagal") }
                                    )
                                }
                            }
                        )
                    },
                    onSaveCurrentToVault = { profileName ->
                        runTask(
                            busyLabel = translateText("Menyimpan keybox aktif ke Vault..."),
                            block = { AegisRootBridge.saveCurrentKeyboxToVault(profileName) },
                            onDone = { res ->
                                refreshVaultAndInspect(checkOnline = false)
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateFormat("Tersimpan di Vault: %s", res.stdout)
                                        else res.stderr.ifBlank { translateText("Gagal menyimpan ke Vault") }
                                    )
                                }
                            }
                        )
                    },
                    onImportFileToVault = {
                        vaultImportPicker.launch(arrayOf("text/xml", "application/xml", "*/*"))
                    },
                    onActivateVaultItem = { fileName ->
                        runTask(
                            busyLabel = translateFormat("Mengaktifkan %s...", fileName),
                            block = { AegisRootBridge.activateVaultKeybox(fileName) },
                            onDone = { res ->
                                refreshVaultAndInspect(checkOnline = true)
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateFormat("Keybox aktif: %s", fileName)
                                        else res.stderr.ifBlank { translateText("Gagal mengaktifkan keybox") }
                                    )
                                }
                            }
                        )
                    },
                    onDeleteVaultItem = { fileName ->
                        runTask(
                            busyLabel = translateFormat("Menghapus %s...", fileName),
                            block = { AegisRootBridge.deleteVaultKeybox(fileName) },
                            onDone = {
                                refreshVaultAndInspect(checkOnline = false)
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        translateFormat("Profil dihapus dari Vault: %s", fileName)
                                    )
                                }
                            }
                        )
                    },
                )

                ActiveSheet.IMPORT_PIF -> ImportPifSheetContent(
                    config = uiState.config,
                    status = uiState.status,
                    onPickPifFile = {
                        pifPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                    onApplyManualPif = { rawText, fileName ->
                        runTask(
                            busyLabel = translateText("Mengimpor fingerprint..."),
                            block = { AegisRootBridge.importManualPifContent(context, rawText, fileName) },
                            onDone = { res ->
                                if (res.isSuccess) activeSheet = ActiveSheet.NONE
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateText("Fingerprint manual diterapkan")
                                        else res.stdout.ifBlank { res.stderr }.ifBlank { translateText("Format PIF tidak valid") }
                                    )
                                }
                            }
                        )
                    },
                    onSwitchToAuto = {
                        runTask(
                            busyLabel = translateText("Mengambil fingerprint otomatis..."),
                            block = { AegisRootBridge.switchToAutoFingerprint() },
                            onDone = {
                                activeSheet = ActiveSheet.NONE
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        translateText("Kembali ke Fingerprint Otomatis")
                                    )
                                }
                            }
                        )
                    }
                )

                ActiveSheet.BETA_PIF -> BetaPifSheetContent(
                    isLoading = betaLoading,
                    isRefreshing = betaRefreshing,
                    cache = betaCache,
                    onRefresh = {
                        if (!betaRefreshing) {
                            betaRefreshing = true
                            scope.launch {
                                val (res, updated) = withContext(Dispatchers.IO) {
                                    AegisRootBridge.refreshBetaDevices()
                                }
                                betaCache = updated
                                betaRefreshing = false
                                snackbarHostState.showSnackbar(
                                    if (res.isSuccess) {
                                        translateFormat("Cache Canary diperbarui (%d perangkat)", updated.items.size)
                                    } else {
                                        res.stdout.ifBlank { res.stderr }
                                            .ifBlank { translateText("Gagal mengambil daftar Canary dari Google") }
                                    }
                                )
                            }
                        }
                    },
                    onSelectDevice = { codename ->
                        activeSheet = ActiveSheet.NONE
                        runTask(
                            busyLabel = translateFormat("Menerapkan fingerprint %s...", codename),
                            block = { AegisRootBridge.applyBetaDevice(codename) },
                            onDone = { res ->
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (res.isSuccess) translateFormat("Fingerprint %s diterapkan", codename)
                                        else res.stdout.ifBlank { translateFormat("Gagal menerapkan %s", codename) }
                                    )
                                }
                            }
                        )
                    }
                )

                ActiveSheet.ACTION_LOG -> ActionLogSheetContent(
                    output = uiState.actionOutput,
                    onClose = { activeSheet = ActiveSheet.NONE }
                )

                ActiveSheet.LANGUAGE -> LanguageSheetContent(
                    selectedTag = currentAppLanguageTag(),
                    onSelectTag = { tag ->
                        activeSheet = ActiveSheet.NONE
                        AppCompatDelegate.setApplicationLocales(
                            if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
                            else LocaleListCompat.forLanguageTags(tag)
                        )
                    }
                )

                ActiveSheet.CREDITS -> CreditsSheetContent(
                    moduleVersion = uiState.status.moduleVersion,
                )

                ActiveSheet.NONE -> Unit
            }
        }
    }

    if (uiState.isBusy) {
        AegisLoadingDialog(
            message = uiState.busyMessage?.takeIf { it.isNotBlank() } ?: uiText("Memproses...")
        )
    }

    if (!uiState.isLoading && !uiState.isBusy && !uiState.status.rootGranted && !rootDialogDismissed) {
        AegisRootRequiredDialog(
            isChecking = checkingRoot,
            onRetryRoot = {
                if (!checkingRoot) {
                    checkingRoot = true
                    scope.launch {
                        val loaded = withContext(Dispatchers.IO) {
                            AegisRootBridge.loadFullState(context)
                        }
                        uiState = loaded
                        checkingRoot = false
                        snackbarHostState.showSnackbar(
                            if (loaded.status.rootGranted) {
                                translateText("Akses root aktif")
                            } else {
                                translateText("Akses root masih belum aktif")
                            }
                        )
                    }
                }
            },
            onDismiss = { rootDialogDismissed = true },
        )
    }

    val activeUpdate = updateInfo
    if (showUpdateDialog && activeUpdate != null && activeUpdate.isUpdateAvailable && !uiState.isBusy) {
        AegisUpdateDialog(
            info = activeUpdate,
            needsReboot = updateNeedsReboot,
            flashError = updateFlashError,
            onUpdateNow = {
                if (activeUpdate.zipUrl.isBlank()) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(activeUpdate.htmlUrl)))
                    } catch (_: Exception) {
                        // Ignore if no browser available
                    }
                } else {
                    updateFlashError = null
                    runTask(
                        busyLabel = translateFormat("Mengunduh & memasang %s...", activeUpdate.latestTag),
                        block = { AegisRootBridge.downloadAndFlashUpdate(activeUpdate.zipUrl) },
                        onDone = { res ->
                            if (res.isSuccess) {
                                updateNeedsReboot = true
                                showUpdateDialog = true
                            } else {
                                updateFlashError = res.stderr.ifBlank { res.stdout }
                                    .ifBlank { translateText("Gagal memasang pembaruan otomatis") }
                                showUpdateDialog = true
                            }
                        }
                    )
                }
            },
            onRebootNow = {
                showUpdateDialog = false
                runTask(
                    busyLabel = translateText("Memulai ulang perangkat..."),
                    block = { AegisRootBridge.rebootDevice() }
                )
            },
            onOpenGithub = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(activeUpdate.htmlUrl)))
                } catch (_: Exception) {
                    // Ignore
                }
            },
            onSkipVersion = {
                prefs.edit().putString("skipped_update_tag", activeUpdate.latestTag).apply()
                AegisUpdateNotifier.dismissNotification(context)
                showUpdateDialog = false
            },
            onDismiss = {
                showUpdateDialog = false
            },
        )
    }
}

// --- Hero Card with Green Dot Status Chips ---
@Composable
private fun HeroIntegrityCard(
    state: AegisUiState,
    keyboxInspection: KeyboxInspection,
    isInspectingKeybox: Boolean,
    onClickKeyboxStatus: () -> Unit,
    onSyncNow: () -> Unit,
    onRunAction: () -> Unit,
) {
    val colors = LocalAegisColors.current
    val kbFileOk = state.status.keyboxPresent && state.status.keyboxValid
    val kbVerifiedOk = kbFileOk && when (keyboxInspection.revocationState) {
        KeyboxRevocationState.VALID -> true
        KeyboxRevocationState.REVOKED,
        KeyboxRevocationState.EXPIRED,
        KeyboxRevocationState.INVALID -> false
        KeyboxRevocationState.ERROR,
        KeyboxRevocationState.UNKNOWN -> false
    }
    val teeOk = state.status.teeAlive
    val pifOk = state.status.pifPresent

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(colors.heroGradient)
            .padding(20.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = uiText("INTEGRITAS & TEE"),
                    color = Color(0xFF93E8F7),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                )

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (state.config.customKeybox) uiText("KEYBOX MANUAL") else uiText("KEYBOX OTOMATIS"),
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val pillBg: Color
            val pillBorder: Color
            val dotColor: Color
            val pillTextColor: Color
            val pillText: String
            when {
                !kbFileOk -> {
                    pillBg = Color(0x38EF4444)
                    pillBorder = Color(0x73FCA5A5)
                    dotColor = Color(0xFFF87171)
                    pillTextColor = Color(0xFFFEE2E2)
                    pillText = uiText("Keybox tidak valid / kosong")
                }
                isInspectingKeybox -> {
                    pillBg = Color(0x3338BDF8)
                    pillBorder = Color(0x667DD3FC)
                    dotColor = Color(0xFF38BDF8)
                    pillTextColor = Color(0xFFE0F2FE)
                    pillText = uiText("Memeriksa keybox...")
                }
                keyboxInspection.revocationState == KeyboxRevocationState.VALID -> {
                    pillBg = Color(0x3822C55E)
                    pillBorder = Color(0x7386EFAC)
                    dotColor = Color(0xFF4ADE80)
                    pillTextColor = Color(0xFFDCFCE7)
                    pillText = uiText("Keybox valid")
                }
                keyboxInspection.revocationState == KeyboxRevocationState.REVOKED -> {
                    pillBg = Color(0x38EF4444)
                    pillBorder = Color(0x73FCA5A5)
                    dotColor = Color(0xFFF87171)
                    pillTextColor = Color(0xFFFEE2E2)
                    pillText = uiText("Keybox revoked")
                }
                keyboxInspection.revocationState == KeyboxRevocationState.EXPIRED -> {
                    pillBg = Color(0x38F59E0B)
                    pillBorder = Color(0x73FCD34D)
                    dotColor = Color(0xFFFBBF24)
                    pillTextColor = Color(0xFFFEF3C7)
                    pillText = uiText("Keybox kedaluwarsa")
                }
                keyboxInspection.revocationState == KeyboxRevocationState.INVALID -> {
                    pillBg = Color(0x38EF4444)
                    pillBorder = Color(0x73FCA5A5)
                    dotColor = Color(0xFFF87171)
                    pillTextColor = Color(0xFFFEE2E2)
                    pillText = uiText("Keybox tidak valid")
                }
                keyboxInspection.revocationState == KeyboxRevocationState.ERROR -> {
                    pillBg = Color(0x38F59E0B)
                    pillBorder = Color(0x73FCD34D)
                    dotColor = Color(0xFFFBBF24)
                    pillTextColor = Color(0xFFFEF3C7)
                    pillText = uiText("Gagal cek revokasi")
                }
                else -> {
                    pillBg = Color(0x38F59E0B)
                    pillBorder = Color(0x73FCD34D)
                    dotColor = Color(0xFFFBBF24)
                    pillTextColor = Color(0xFFFEF3C7)
                    pillText = uiText("Belum diverifikasi")
                }
            }

            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(1.dp, pillBorder, CircleShape)
                    .clickable(onClick = onClickKeyboxStatus)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isInspectingKeybox && kbFileOk) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        strokeWidth = 1.6.dp,
                        color = dotColor,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = pillText,
                    color = pillTextColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HeroStatusChip(
                    modifier = Modifier.weight(1f),
                    label = "Keybox",
                    active = kbVerifiedOk,
                )
                HeroStatusChip(
                    modifier = Modifier.weight(1f),
                    label = "TEE",
                    active = teeOk,
                )
                HeroStatusChip(
                    modifier = Modifier.weight(1f),
                    label = "PIF",
                    active = pifOk,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HeroButton(
                    modifier = Modifier.weight(1f),
                    icon = AegisIconType.REFRESH,
                    label = uiText("Sinkronkan Sekarang"),
                    enabled = !state.isBusy,
                    onClick = onSyncNow,
                )
                HeroButton(
                    modifier = Modifier.weight(1f),
                    icon = AegisIconType.PLAY,
                    label = uiText("Jalankan Aksi"),
                    enabled = !state.isBusy,
                    onClick = onRunAction,
                )
            }
        }
    }
}

@Composable
private fun HeroStatusChip(
    modifier: Modifier = Modifier,
    label: String,
    active: Boolean,
) {
    val bg = if (active) Color(0x3322C55E) else Color(0x2EFBBF24)
    val border = if (active) Color(0x5986EFAC) else Color(0x59FDE047)
    val fg = if (active) Color(0xFFBBF7D0) else Color(0xFFFEF08A)
    val dotColor = if (active) Color(0xFF4ADE80) else Color(0xFFFBBF24)

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeroButton(
    modifier: Modifier = Modifier,
    icon: AegisIconType,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier,
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = Color.White.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            LucideIcon(
                type = icon,
                tint = Color.White,
                size = 14.dp,
                strokeWidthDp = 2.1.dp,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    val colors = LocalAegisColors.current
    Text(
        text = title,
        color = colors.accent,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

@Composable
private fun GroupedCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalAegisColors.current
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.borderSoft),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingListRow(
    icon: AegisIconType,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val colors = LocalAegisColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            LucideIcon(
                type = icon,
                tint = iconTint,
                size = 18.dp,
                strokeWidthDp = 2.dp,
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                color = colors.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }

        trailing()
    }
}

@Composable
private fun AutomationTile(
    modifier: Modifier = Modifier,
    icon: AegisIconType,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalAegisColors.current
    val borderColor = if (checked) colors.accent.copy(alpha = 0.35f) else colors.borderSoft

    Surface(
        modifier = modifier,
        onClick = onToggle,
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(iconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    LucideIcon(
                        type = icon,
                        tint = iconTint,
                        size = 18.dp,
                        strokeWidthDp = 2.dp,
                    )
                }

                CapsuleSwitch(
                    checked = checked,
                    onCheckedChange = { onToggle() }
                )
            }

            Column {
                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun SpoofPillChip(
    modifier: Modifier = Modifier,
    label: String,
    active: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalAegisColors.current
    val bg = if (active) colors.accentSoft else colors.surfaceCard
    val border = if (active) colors.accent.copy(alpha = 0.35f) else colors.borderSoft

    Surface(
        modifier = modifier,
        onClick = onToggle,
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.dp, border),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = colors.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(6.dp))
            CapsuleSwitch(
                checked = active,
                onCheckedChange = { onToggle() },
                width = 36.dp,
                height = 20.dp,
            )
        }
    }
}

@Composable
private fun RomTile(
    modifier: Modifier = Modifier,
    icon: AegisIconType,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalAegisColors.current
    val borderColor = if (active) colors.accent.copy(alpha = 0.38f) else colors.borderSoft

    Surface(
        modifier = modifier,
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(iconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    LucideIcon(
                        type = icon,
                        tint = iconTint,
                        size = 18.dp,
                        strokeWidthDp = 2.dp,
                    )
                }

                CapsuleSwitch(
                    checked = active,
                    onCheckedChange = { onClick() },
                )
            }

            Column {
                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun CapsuleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    width: Dp = 46.dp,
    height: Dp = 26.dp,
) {
    val colors = LocalAegisColors.current
    val trackColor = if (checked) colors.accent else colors.subtle
    val borderColor = if (checked) colors.accent else colors.borderSoft
    val thumbSize = height - 6.dp

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .clip(CircleShape)
            .background(trackColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable { onCheckedChange(!checked) }
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(thumbSize)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
private fun PillTag(
    text: String,
    isPositive: Boolean,
) {
    val colors = LocalAegisColors.current
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (isPositive) colors.okSoft else colors.subtle)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = if (isPositive) colors.okText else colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun FloatingCapsuleNav(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
) {
    val colors = LocalAegisColors.current
    val navIcons = listOf(
        AegisIconType.HOME,
        AegisIconType.GRID,
        AegisIconType.SHIELD,
        AegisIconType.SLIDERS,
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = colors.navBackground,
            border = BorderStroke(1.dp, colors.borderSoft),
            shadowElevation = 6.dp,
            modifier = Modifier.width(264.dp),
        ) {
            Row(
                modifier = Modifier.padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                navIcons.forEachIndexed { index, icon ->
                    NavPillItem(
                        modifier = Modifier.weight(1f),
                        icon = icon,
                        selected = selectedTab == index,
                        onClick = { onSelectTab(index) }
                    )
                }
            }
        }
    }
}

@Composable
private fun NavPillItem(
    modifier: Modifier = Modifier,
    icon: AegisIconType,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalAegisColors.current
    Surface(
        modifier = modifier,
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) colors.accent else Color.Transparent,
    ) {
        Box(
            modifier = Modifier.padding(vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            LucideIcon(
                type = icon,
                tint = if (selected) Color.White else colors.textSecondary,
                size = 20.dp,
                strokeWidthDp = if (selected) 2.2.dp else 1.9.dp,
            )
        }
    }
}

// --- Bottom Sheets ---
@Composable
private fun LanguageSheetContent(
    selectedTag: String,
    onSelectTag: (String) -> Unit,
) {
    val colors = LocalAegisColors.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.app_language),
            color = colors.textPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.app_language_description),
            color = colors.textSecondary,
            fontSize = 12.sp,
        )
        Spacer(modifier = Modifier.height(4.dp))

        // System Default Option
        val isSystemSelected = selectedTag.isEmpty()
        Surface(
            onClick = { onSelectTag("") },
            shape = RoundedCornerShape(16.dp),
            color = if (isSystemSelected) colors.accentSoft else colors.subtle,
            border = BorderStroke(1.dp, if (isSystemSelected) colors.accent else colors.borderSoft),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(text = "🌐", fontSize = 16.sp)
                    Text(
                        text = stringResource(R.string.language_system_default),
                        color = if (isSystemSelected) colors.accent else colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (isSystemSelected) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                    )
                }
            }
        }

        // 7 Supported Languages
        SUPPORTED_APP_LANGUAGES.forEach { option ->
            val selected = selectedTag == option.tag
            Surface(
                onClick = { onSelectTag(option.tag) },
                shape = RoundedCornerShape(16.dp),
                color = if (selected) colors.accentSoft else colors.subtle,
                border = BorderStroke(1.dp, if (selected) colors.accent else colors.borderSoft),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(text = option.flag, fontSize = 16.sp)
                        Text(
                            text = option.nativeName,
                            color = if (selected) colors.accent else colors.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(colors.accent)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))
    }
}

@Composable
private fun IntervalSheetContent(
    currentSec: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = LocalAegisColors.current
    val options = listOf(
        1800 to uiFormat("%d menit", 30),
        3600 to uiFormat("%d jam", 1),
        10800 to uiFormat("%d jam", 3),
        21600 to uiFormat("%d jam", 6),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(uiText("Interval penyegaran"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(uiText("Pilih jarak waktu penyegaran otomatis."), color = colors.textSecondary, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(4.dp))

        options.forEach { (sec, label) ->
            val selected = currentSec == sec
            Surface(
                onClick = { onSelect(sec) },
                shape = RoundedCornerShape(16.dp),
                color = if (selected) colors.accentSoft else colors.subtle,
                border = BorderStroke(1.dp, if (selected) colors.accent else colors.borderSoft),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        color = if (selected) colors.accent else colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(colors.accent)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(18.dp))
    }
}

@Composable
private fun TargetAppsSheetContent(
    apps: List<TargetAppItem>,
    onToggleApp: (TargetAppItem) -> Unit,
) {
    val colors = LocalAegisColors.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter {
            it.appName.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 540.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(uiText("Aplikasi target"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(
            uiText("GMS, Play Store, dan GSF dikunci aktif agar atestasi berjalan stabil."),
            color = colors.textSecondary,
            fontSize = 12.sp,
        )

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(uiText("Cari nama aplikasi atau package..."), fontSize = 12.5.sp) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            filtered.forEach { item ->
                Surface(
                    onClick = { if (!item.isForcedCore) onToggleApp(item) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (item.enabled) colors.accentSoft else colors.subtle,
                    border = BorderStroke(1.dp, if (item.enabled) colors.accent else colors.borderSoft),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.appName,
                                color = colors.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.packageName,
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        if (item.isForcedCore) {
                            PillTag(text = uiText("INTI (!)"), isPositive = true)
                        } else {
                            CapsuleSwitch(
                                checked = item.enabled,
                                onCheckedChange = { onToggleApp(item) },
                                width = 42.dp,
                                height = 24.dp,
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun KeyboxSheetContent(
    config: AegisConfig,
    status: AegisSystemStatus,
    onPickXmlFile: () -> Unit,
    onApplyManualXml: (String, String) -> Unit,
    onApplyAuto: (String) -> Unit,
) {
    val colors = LocalAegisColors.current
    var pasteXml by remember { mutableStateOf("") }
    var gistUrlInput by remember(config.keyboxUrl) { mutableStateOf(config.keyboxUrl) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(uiText("Pengelolaan Keybox"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(
            if (config.customKeybox) {
                uiFormat("Keybox manual aktif (%s).", status.keyboxName.ifBlank { "keybox.xml" })
            } else {
                uiText("Mode otomatis aktif. Impor berkas XML, tempel isi XML, atau perbarui tautan Gist.")
            },
            color = colors.textSecondary,
            fontSize = 12.sp,
        )

        OutlinedTextField(
            value = gistUrlInput,
            onValueChange = { gistUrlInput = it },
            label = { Text(uiText("URL Raw Gist (Otomatis)"), fontSize = 12.sp) },
            placeholder = { Text(AegisConfig.DEFAULT_KEYBOX_URL, fontSize = 11.5.sp) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedButton(
            onClick = { onApplyAuto(gistUrlInput) },
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = if (config.customKeybox) uiText("Aktifkan Mode Otomatis & Sinkronkan") else uiText("Simpan URL & Sinkronkan Sekarang"),
                color = colors.cyan,
                fontWeight = FontWeight.Bold,
            )
        }

        HorizontalDivider(color = colors.borderSoft)

        Button(
            onClick = onPickXmlFile,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(uiText("Pilih Berkas keybox.xml dari Penyimpanan"), fontWeight = FontWeight.Bold)
        }

        OutlinedTextField(
            value = pasteXml,
            onValueChange = { pasteXml = it },
            label = { Text(uiText("Atau tempel isi XML Keybox"), fontSize = 12.sp) },
            placeholder = { Text("<AndroidAttestation>...</AndroidAttestation>", fontSize = 12.sp) },
            minLines = 3,
            maxLines = 6,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedButton(
            onClick = { onApplyManualXml(pasteXml, "pasted-keybox.xml") },
            enabled = pasteXml.isNotBlank(),
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(uiText("Terapkan XML yang Ditempel"), fontWeight = FontWeight.Bold)
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ImportPifSheetContent(
    config: AegisConfig,
    status: AegisSystemStatus,
    onPickPifFile: () -> Unit,
    onApplyManualPif: (String, String) -> Unit,
    onSwitchToAuto: () -> Unit,
) {
    val colors = LocalAegisColors.current
    var pastePif by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(uiText("Fingerprint (pif.json / pif.prop)"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(
            if (config.customPif) {
                uiFormat(
                    "Mode manual aktif (%s). Pembaruan otomatis tidak akan menimpa identitas ini.",
                    status.pifName.ifBlank { "custom.pif.prop" }
                )
            } else {
                uiText("Impor berkas pif.json atau pif.prop dari penyimpanan, atau tempel isinya langsung.")
            },
            color = colors.textSecondary,
            fontSize = 12.sp,
        )

        Button(
            onClick = onPickPifFile,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(uiText("Pilih Berkas pif.json / pif.prop"), fontWeight = FontWeight.Bold)
        }

        OutlinedTextField(
            value = pastePif,
            onValueChange = { pastePif = it },
            label = { Text(uiText("Atau tempel isi pif.json / pif.prop"), fontSize = 12.sp) },
            placeholder = { Text("FINGERPRINT=google/...\nSECURITY_PATCH=2026-...", fontSize = 12.sp) },
            minLines = 4,
            maxLines = 7,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedButton(
            onClick = {
                val fn = if (pastePif.trim().startsWith("{")) "pasted.pif.json" else "pasted.pif.prop"
                onApplyManualPif(pastePif, fn)
            },
            enabled = pastePif.isNotBlank(),
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(uiText("Terapkan PIF yang Ditempel"), fontWeight = FontWeight.Bold)
        }

        if (config.customPif) {
            TextButton(
                onClick = onSwitchToAuto,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(uiText("Kembalikan ke Fingerprint Otomatis"), color = colors.cyan, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun AegisUpdateDialog(
    info: AppUpdateInfo,
    needsReboot: Boolean,
    flashError: String?,
    onUpdateNow: () -> Unit,
    onRebootNow: () -> Unit,
    onOpenGithub: () -> Unit,
    onSkipVersion: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAegisColors.current
    val sizeMb = if (info.assetSizeBytes > 0L) {
        String.format(java.util.Locale.US, "%.1f MB", info.assetSizeBytes / (1024.0 * 1024.0))
    } else {
        ""
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = !needsReboot,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.borderSoft),
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (needsReboot) colors.okSoft else colors.accentSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        LucideIcon(
                            type = if (needsReboot) AegisIconType.SHIELD else AegisIconType.DOWNLOAD,
                            tint = if (needsReboot) colors.okText else colors.accent,
                            size = 22.dp,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (needsReboot) uiText("Pembaruan Terpasang") else uiText("Pembaruan Tersedia"),
                            color = colors.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${info.currentVersion} → ${info.latestTag}",
                            color = colors.accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }

                if (needsReboot) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.okSoft,
                        border = BorderStroke(1.dp, colors.okText.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = uiText("Modul dan aplikasi pendamping berhasil diperbarui. Mulai ulang perangkat agar perubahan aktif sepenuhnya."),
                            color = colors.okText,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                } else {
                    if (info.assetName.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PillTag(text = info.assetName, isPositive = true)
                            if (sizeMb.isNotBlank()) {
                                PillTag(text = sizeMb, isPositive = false)
                            }
                        }
                    }

                    if (info.changelog.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.subtle,
                            border = BorderStroke(1.dp, colors.borderSoft),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp),
                        ) {
                            Column(
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                            ) {
                                Text(
                                    text = info.changelog,
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        }
                    }

                    if (!flashError.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.dangerSoft,
                            border = BorderStroke(1.dp, colors.dangerText.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = flashError,
                                    color = colors.dangerText,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                )
                                Text(
                                    text = uiText("Buka halaman rilis GitHub"),
                                    color = colors.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable(onClick = onOpenGithub),
                                )
                            }
                        }
                    }
                }

                if (needsReboot) {
                    Button(
                        onClick = onRebootNow,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = uiText("Mulai Ulang Sekarang"),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.borderSoft),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = uiText("Nanti saja"),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Button(
                        onClick = onUpdateNow,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        LucideIcon(type = AegisIconType.DOWNLOAD, tint = Color.White, size = 16.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = uiText("Perbarui Sekarang"),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onSkipVersion,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, colors.borderSoft),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = uiText("Lewati versi"),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, colors.borderSoft),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = uiText("Nanti saja"),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AegisRootRequiredDialog(
    isChecking: Boolean,
    onRetryRoot: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAegisColors.current
    var langMenuExpanded by remember { mutableStateOf(false) }
    val selectedTag = currentAppLanguageTag()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.borderSoft),
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.warnSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        LucideIcon(
                            type = AegisIconType.SHIELD,
                            tint = colors.warnText,
                            size = 22.dp,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiText("Akses Root Diperlukan"),
                            color = colors.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = uiText("Superuser belum aktif untuk Aegis"),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Box {
                        Surface(
                            onClick = { langMenuExpanded = true },
                            enabled = !isChecking,
                            shape = CircleShape,
                            color = colors.subtle,
                            border = BorderStroke(1.dp, colors.borderSoft),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                LucideIcon(
                                    type = AegisIconType.GLOBE,
                                    tint = colors.accent,
                                    size = 14.dp,
                                )
                                Text(
                                    text = activeLanguageShortBadge(),
                                    color = colors.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = langMenuExpanded,
                            onDismissRequest = { langMenuExpanded = false },
                            containerColor = colors.surfaceCard,
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.language_system_default),
                                        color = if (selectedTag.isEmpty()) colors.accent else colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = if (selectedTag.isEmpty()) FontWeight.Bold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    langMenuExpanded = false
                                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
                                }
                            )
                            SUPPORTED_APP_LANGUAGES.forEach { lang ->
                                val isSelected = selectedTag == lang.tag
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "${lang.flag}  ${lang.nativeName}",
                                            color = if (isSelected) colors.accent else colors.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        langMenuExpanded = false
                                        AppCompatDelegate.setApplicationLocales(
                                            LocaleListCompat.forLanguageTags(lang.tag)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                Text(
                    text = uiText("Aegis membutuhkan akses Root (Superuser) untuk mengelola modul, keybox, dan fingerprint. Aktifkan izin root terlebih dahulu di root manager Anda."),
                    color = colors.textSecondary,
                    fontSize = 12.5.sp,
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.subtle,
                    border = BorderStroke(1.dp, colors.borderSoft),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = uiText("• Magisk: ketuk Periksa Akses Root lalu pilih Izinkan."),
                            color = colors.textPrimary,
                            fontSize = 11.5.sp,
                        )
                        Text(
                            text = uiText("• KernelSU / APatch: buka manager → Superuser → aktifkan Aegis, lalu kembali ke sini."),
                            color = colors.textPrimary,
                            fontSize = 11.5.sp,
                        )
                    }
                }

                Button(
                    onClick = onRetryRoot,
                    enabled = !isChecking,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = uiText("Periksa Akses Root"),
                        fontWeight = FontWeight.Bold,
                    )
                }

                TextButton(
                    onClick = onDismiss,
                    enabled = !isChecking,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = uiText("Nanti saja"),
                        color = colors.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun AegisLoadingDialog(
    message: String,
) {
    val colors = LocalAegisColors.current
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.borderSoft),
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 3.dp,
                    color = colors.accent,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = message,
                        color = colors.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = uiText("Mohon tunggu, sedang diproses..."),
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun BetaPifSheetContent(
    isLoading: Boolean,
    isRefreshing: Boolean,
    cache: BetaCanaryCache,
    onRefresh: () -> Unit,
    onSelectDevice: (String) -> Unit,
) {
    val colors = LocalAegisColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 500.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = uiText("Fingerprint beta (Canary)"),
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                val metaText = if (cache.updatedAt.isNotBlank()) {
                    uiFormat("Cache lokal · diperbarui %s", cache.updatedAt)
                } else {
                    uiText("Ambil langsung dari Google lalu simpan di cache lokal.")
                }
                Text(
                    text = metaText,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Surface(
                onClick = onRefresh,
                enabled = !isRefreshing && !isLoading,
                shape = CircleShape,
                color = colors.accentSoft,
                border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.25f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                    } else {
                        LucideIcon(
                            type = AegisIconType.REFRESH,
                            tint = colors.accent,
                            size = 14.dp,
                        )
                    }
                    Text(
                        text = uiText("Segarkan"),
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        if (isLoading || isRefreshing) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = colors.accent)
                Text(
                    text = if (isRefreshing) {
                        uiText("Mengambil daftar Pixel Canary terbaru dari Google...")
                    } else {
                        uiText("Memuat cache lokal...")
                    },
                    color = colors.textSecondary,
                    fontSize = 12.5.sp,
                )
            }
        } else if (cache.items.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.subtle,
                border = BorderStroke(1.dp, colors.borderSoft),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = uiText("Cache lokal masih kosong"),
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = uiText("Ketuk Segarkan untuk mengambil semua kandidat Pixel Canary langsung dari server Google dan menyimpannya di perangkat."),
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                cache.items.forEach { item ->
                    Surface(
                        onClick = { onSelectDevice(item.codename) },
                        shape = RoundedCornerShape(16.dp),
                        color = colors.subtle,
                        border = BorderStroke(1.dp, colors.borderSoft),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.model.ifBlank { item.codename },
                                    color = colors.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val detail = buildString {
                                    append(item.codename)
                                    if (item.securityPatch.isNotBlank()) {
                                        append(" · ")
                                        append(item.securityPatch)
                                    }
                                    if (item.buildId.isNotBlank()) {
                                        append(" · ")
                                        append(item.buildId)
                                    }
                                }
                                Text(
                                    text = detail,
                                    color = colors.textSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(uiText("Terapkan"), color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.width(4.dp))
                                LucideIcon(type = AegisIconType.CHEVRON_RIGHT, tint = colors.accent, size = 14.dp)
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun AppIsolationSheetContent(
    app: TargetAppItem,
    denyListAvailable: Boolean,
    onSave: (enableTarget: Boolean, mode: String, enableDenyList: Boolean?) -> Unit,
) {
    val colors = LocalAegisColors.current
    var targetEnabled by remember(app.packageName) { mutableStateOf(app.enabled) }
    var selectedMode by remember(app.packageName) { mutableStateOf(app.mode) }
    var denyEnabled by remember(app.packageName) { mutableStateOf(app.inDenyList) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            Text(
                text = app.appName,
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = app.packageName,
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
        }

        // Target TrickyStore toggle
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.subtle,
            border = BorderStroke(1.dp, colors.borderSoft),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = uiText("Target TrickyStore"),
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (app.isForcedCore) {
                            uiText("Aplikasi inti dikunci aktif demi stabilitas Play Integrity")
                        } else {
                            uiText("Masukkan ke target.txt untuk atestasi TEE/Keybox")
                        },
                        color = colors.textSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                CapsuleSwitch(
                    checked = if (app.isForcedCore) true else targetEnabled,
                    onCheckedChange = { if (!app.isForcedCore) targetEnabled = it }
                )
            }
        }

        // Attestation Mode Selector
        if (targetEnabled || app.isForcedCore) {
            Text(
                text = uiText("MODE ATESTASI"),
                color = colors.accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            )
            val modes = listOf(
                Triple("auto", "Auto", uiText("Bawaan (biarkan engine menentukan)")),
                Triple("gen", "Generate (!)", uiText("Paksa generate rantai sertifikat dari keybox")),
                Triple("hack", "Hack (?)", uiText("Modifikasi sertifikat leaf saja")),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                modes.forEach { (id, title, desc) ->
                    val active = selectedMode == id
                    Surface(
                        onClick = { selectedMode = id },
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) colors.accentSoft else colors.subtle,
                        border = BorderStroke(1.dp, if (active) colors.accent else colors.borderSoft),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    color = if (active) colors.accent else colors.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = desc,
                                    color = colors.textSecondary,
                                    fontSize = 11.5.sp,
                                )
                            }
                            if (active) {
                                PillTag(text = uiText("Dipilih"), isPositive = true)
                            }
                        }
                    }
                }
            }
        }

        // DenyList Toggle
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.subtle,
            border = BorderStroke(1.dp, colors.borderSoft),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Magisk / Zygisk DenyList",
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (denyListAvailable) {
                            uiText("Sembunyikan mount modul & jejak root dari aplikasi ini")
                        } else {
                            uiText("CLI Magisk DenyList tidak tersedia (kelola lewat KernelSU/APatch)")
                        },
                        color = colors.textSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                CapsuleSwitch(
                    checked = denyEnabled,
                    onCheckedChange = { if (denyListAvailable) denyEnabled = it }
                )
            }
        }

        Button(
            onClick = {
                onSave(
                    if (app.isForcedCore) true else targetEnabled,
                    selectedMode,
                    if (denyListAvailable) denyEnabled else null,
                )
            },
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(uiText("Simpan Perubahan"), fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
        }

        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun AdGuardSheetContent(
    status: AdGuardStatus,
    isLoading: Boolean,
    onToggleHosts: (Boolean) -> Unit,
    onUpdateHosts: (String) -> Unit,
    onSetPrivateDns: (mode: String, hostname: String) -> Unit,
) {
    val colors = LocalAegisColors.current
    var hostsUrlInput by remember(status.hostsUrl) { mutableStateOf(status.hostsUrl) }
    var customDnsInput by remember(status.privateDnsHost) {
        mutableStateOf(status.privateDnsHost.ifBlank { "dns.adguard-dns.com" })
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 580.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Ad & Tracker Guard",
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            PillTag(
                text = if (status.hostsEnabled) uiText("Hosts Aktif") else uiText("Hosts Mati"),
                isPositive = status.hostsEnabled,
            )
        }

        // Systemless Hosts Card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.subtle,
            border = BorderStroke(1.dp, colors.borderSoft),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Systemless Hosts",
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (status.blockedDomains > 0) {
                                uiFormat("%,d domain diblokir%s", status.blockedDomains, if (status.hostsUpdatedAt.isNotBlank()) " · ${status.hostsUpdatedAt}" else "")
                            } else {
                                uiText("Blokir iklan & pelacak di level /system/etc/hosts")
                            },
                            color = colors.textSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    CapsuleSwitch(
                        checked = status.hostsEnabled,
                        onCheckedChange = { onToggleHosts(it) }
                    )
                }

                // Source presets
                val presets = listOf(
                    "StevenBlack" to AdGuardStatus.DEFAULT_HOSTS_URL,
                    "AdAway" to AdGuardStatus.PRESET_ADAWAY_URL,
                    "OISD Small" to AdGuardStatus.PRESET_OISD_SMALL_URL,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { (label, presetUrl) ->
                        val active = hostsUrlInput.trim() == presetUrl
                        Surface(
                            onClick = { hostsUrlInput = presetUrl },
                            shape = CircleShape,
                            color = if (active) colors.accent else colors.surfaceCard,
                            border = BorderStroke(1.dp, if (active) colors.accent else colors.borderSoft),
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color.White else colors.textSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = hostsUrlInput,
                    onValueChange = { hostsUrlInput = it },
                    placeholder = { Text("https://raw.githubusercontent.com/...", fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = { onUpdateHosts(hostsUrlInput) },
                    enabled = !isLoading,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = uiText("Perbarui & Aktifkan Daftar Hosts"),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // Private DNS Section
        Text(
            text = "PRIVATE DNS (DoT)",
            color = colors.accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.subtle,
            border = BorderStroke(1.dp, colors.borderSoft),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = when (status.privateDnsMode) {
                        "hostname" -> uiFormat("Aktif: %s", status.privateDnsHost.ifBlank { "-" })
                        "opportunistic" -> uiText("Mode: Otomatis (Opportunistic)")
                        else -> uiText("Mode: Nonaktif")
                    },
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )

                val dnsPresets = listOf(
                    Triple(uiText("Mati"), "off", ""),
                    Triple(uiText("Otomatis"), "opportunistic", ""),
                    Triple("AdGuard DNS", "hostname", "dns.adguard-dns.com"),
                    Triple("Cloudflare", "hostname", "one.one.one.one"),
                    Triple("Quad9", "hostname", "dns.quad9.net"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    dnsPresets.forEach { (label, mode, host) ->
                        val active = status.privateDnsMode == mode &&
                            (mode != "hostname" || status.privateDnsHost.equals(host, ignoreCase = true))
                        Surface(
                            onClick = {
                                if (mode == "hostname") customDnsInput = host
                                onSetPrivateDns(mode, host)
                            },
                            shape = CircleShape,
                            color = if (active) colors.accent else colors.surfaceCard,
                            border = BorderStroke(1.dp, if (active) colors.accent else colors.borderSoft),
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color.White else colors.textSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = customDnsInput,
                        onValueChange = { customDnsInput = it },
                        placeholder = { Text("dns.adguard-dns.com", fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        onClick = { onSetPrivateDns("hostname", customDnsInput) },
                        shape = RoundedCornerShape(12.dp),
                        color = colors.accentSoft,
                        border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.3f)),
                    ) {
                        Text(
                            text = uiText("Terapkan"),
                            color = colors.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun KeyboxVaultSheetContent(
    inspection: KeyboxInspection,
    isInspecting: Boolean,
    vaultItems: List<KeyboxVaultItem>,
    onCheckRevocation: () -> Unit,
    onAutoFallback: () -> Unit,
    onSaveCurrentToVault: (String) -> Unit,
    onImportFileToVault: () -> Unit,
    onActivateVaultItem: (String) -> Unit,
    onDeleteVaultItem: (String) -> Unit,
) {
    val colors = LocalAegisColors.current
    var saveName by remember { mutableStateOf("") }

    val (stateBg, stateFg, stateLabel) = when (inspection.revocationState) {
        KeyboxRevocationState.VALID -> Triple(colors.okSoft, colors.okText, "VALID")
        KeyboxRevocationState.REVOKED -> Triple(colors.dangerSoft, colors.dangerText, "REVOKED")
        KeyboxRevocationState.EXPIRED -> Triple(colors.warnSoft, colors.warnText, "EXPIRED")
        KeyboxRevocationState.INVALID -> Triple(colors.dangerSoft, colors.dangerText, "INVALID")
        KeyboxRevocationState.ERROR -> Triple(colors.dangerSoft, colors.dangerText, "ERROR")
        KeyboxRevocationState.UNKNOWN -> Triple(colors.accentSoft, colors.accent, uiText("LOKAL"))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 580.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Keybox Vault & Revocation",
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Surface(shape = CircleShape, color = stateBg) {
                Text(
                    text = stateLabel,
                    color = stateFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }

        // Active Keybox Inspection Card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.subtle,
            border = BorderStroke(1.dp, colors.borderSoft),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = inspection.keyboxName.ifBlank { "keybox.xml" },
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = inspection.statusMessage.ifBlank {
                        uiText("Ketuk Cek Revokasi untuk memeriksa serial terhadap server Google.")
                    },
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillTag(text = "EC: ${inspection.ecKeyCount}", isPositive = inspection.ecKeyCount > 0)
                    PillTag(text = "RSA: ${inspection.rsaKeyCount}", isPositive = inspection.rsaKeyCount > 0)
                    PillTag(text = "Cert: ${inspection.certCount}", isPositive = inspection.certCount > 0)
                    if (inspection.rootType.isNotBlank()) {
                        val rootOk = inspection.rootType.startsWith("Google", ignoreCase = true)
                        PillTag(text = inspection.rootType, isPositive = rootOk)
                    }
                    if (inspection.earliestExpiry.isNotBlank()) {
                        PillTag(text = inspection.earliestExpiry, isPositive = !inspection.isExpired)
                    }
                    if (inspection.crlCheckedCount > 0) {
                        PillTag(text = "CRL: ${inspection.crlCheckedCount}", isPositive = true)
                    }
                }
                if (inspection.warnings.isNotEmpty()) {
                    Text(
                        text = inspection.warnings.joinToString(" · "),
                        color = colors.warnText,
                        fontSize = 11.5.sp,
                    )
                }
                if (inspection.revokedSerials.isNotEmpty()) {
                    Text(
                        text = "Revoked serial: ${inspection.revokedSerials.joinToString(", ")}",
                        color = colors.dangerText,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }

                val needsFallback = inspection.revocationState == KeyboxRevocationState.REVOKED ||
                    inspection.revocationState == KeyboxRevocationState.INVALID ||
                    inspection.revocationState == KeyboxRevocationState.EXPIRED

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onCheckRevocation,
                        enabled = !isInspecting,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (isInspecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = if (isInspecting) uiText("Memeriksa...") else uiText("Cek Revokasi Google"),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (vaultItems.any { !it.isActive }) {
                        OutlinedButton(
                            onClick = onAutoFallback,
                            enabled = !isInspecting,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (needsFallback) colors.dangerText else colors.borderSoft
                            ),
                        ) {
                            Text(
                                text = "Auto-Fallback",
                                color = if (needsFallback) colors.dangerText else colors.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        // Save / Import to Vault
        Text(
            text = "KEYBOX VAULT (${vaultItems.size})",
            color = colors.accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = saveName,
                onValueChange = { saveName = it },
                placeholder = { Text(uiText("Nama profil (opsional)"), fontSize = 12.sp) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            )
            Surface(
                onClick = {
                    onSaveCurrentToVault(saveName)
                    saveName = ""
                },
                shape = RoundedCornerShape(12.dp),
                color = colors.accentSoft,
                border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.3f)),
            ) {
                Text(
                    text = uiText("Simpan Aktif"),
                    color = colors.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                )
            }
        }

        OutlinedButton(
            onClick = onImportFileToVault,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            LucideIcon(type = AegisIconType.UPLOAD, tint = colors.accent, size = 15.dp)
            Spacer(modifier = Modifier.width(6.dp))
            Text(uiText("Tambah berkas keybox.xml ke Vault"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        }

        if (vaultItems.isEmpty()) {
            Text(
                text = uiText("Belum ada profil tersimpan di Vault. Simpan keybox aktif atau impor berkas XML untuk berpindah cepat."),
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                vaultItems.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (item.isActive) colors.accentSoft else colors.subtle,
                        border = BorderStroke(
                            1.dp,
                            if (item.isActive) colors.accent else colors.borderSoft
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.fileName,
                                    color = colors.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${item.sizeBytes} B · #${item.sha256Short}",
                                    color = colors.textSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            if (item.isActive) {
                                PillTag(text = uiText("Aktif"), isPositive = true)
                            } else {
                                Surface(
                                    onClick = { onActivateVaultItem(item.fileName) },
                                    shape = CircleShape,
                                    color = colors.accent,
                                ) {
                                    Text(
                                        text = uiText("Pakai"),
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            Surface(
                                onClick = { onDeleteVaultItem(item.fileName) },
                                shape = CircleShape,
                                color = colors.dangerSoft,
                            ) {
                                Text(
                                    text = uiText("Hapus"),
                                    color = colors.dangerText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ActionLogSheetContent(
    output: String,
    onClose: () -> Unit,
) {
    val colors = LocalAegisColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(uiText("Keluaran Aksi Modul"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.subtle,
            border = BorderStroke(1.dp, colors.borderSoft),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp),
        ) {
            Text(
                text = output,
                color = colors.textPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            )
        }
        Button(
            onClick = onClose,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(uiText("Tutup"), fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

private enum class CreditCategory {
    ALL,
    MODULE,
    APP,
}

private data class CreditUpstreamEntry(
    val id: String,
    val name: String,
    val author: String,
    val sourceLabel: String,
    val license: String,
    val category: CreditCategory,
    val summaryKey: String,
)

@Composable
private fun CreditsSheetContent(
    moduleVersion: String,
) {
    val colors = LocalAegisColors.current
    var selectedFilter by remember { mutableStateOf(CreditCategory.ALL) }
    var expandedId by remember { mutableStateOf<String?>("pif_fork") }
    var activeLicense by remember { mutableStateOf<String?>(null) }

    val entries = remember {
        listOf(
            CreditUpstreamEntry(
                id = "pif_fork",
                name = "PlayIntegrityFork",
                author = "osm0sis (chiteroman & Displax)",
                sourceLabel = "GitHub · osm0sis/PlayIntegrityFork",
                license = "GPL-3.0",
                category = CreditCategory.MODULE,
                summaryKey = "Engine spoof Zygisk (zygisk/*.so, classes.dex) serta skrip autopif4.sh, migrate.sh, killpi.sh, common_setup.sh, common_func.sh, dan app_replace_list.txt.",
            ),
            CreditUpstreamEntry(
                id = "pif_inject",
                name = "PlayIntegrityFix (inject-s)",
                author = "chiteroman / KOWX712",
                sourceLabel = "GitHub · KOWX712/PlayIntegrityFix",
                license = "GPL-3.0",
                category = CreditCategory.MODULE,
                summaryKey = "Utilitas helper sleep_pause di common_func.sh untuk kompatibilitas KernelSU dan APatch.",
            ),
            CreditUpstreamEntry(
                id = "teesim",
                name = "TEESimulator / TEESimulator-RS",
                author = "JingMatrix & RS Contributors (TrickyStore)",
                sourceLabel = "GitHub · JingMatrix/TEESimulator",
                license = "GPL-3.0",
                category = CreditCategory.MODULE,
                summaryKey = "Engine atestasi hardware (libTEESimulator.so, libinject.so, libsupervisor.so, libcertgen.so, tee_classes.dex, dan daemon).",
            ),
            CreditUpstreamEntry(
                id = "androidx",
                name = "AndroidX & Jetpack Compose",
                author = "Google / AOSP",
                sourceLabel = "AOSP · androidx.compose",
                license = "Apache-2.0",
                category = CreditCategory.APP,
                summaryKey = "Framework antarmuka native Material 3 (activity-compose, compose.ui, foundation, material3, appcompat).",
            ),
            CreditUpstreamEntry(
                id = "kotlin",
                name = "Kotlin Standard Library",
                author = "JetBrains",
                sourceLabel = "GitHub · JetBrains/kotlin",
                license = "Apache-2.0",
                category = CreditCategory.APP,
                summaryKey = "Pustaka standar dan runtime bahasa Kotlin untuk aplikasi pendamping Aegis.",
            ),
            CreditUpstreamEntry(
                id = "lucide",
                name = "Lucide Icons",
                author = "Lucide Contributors",
                sourceLabel = "GitHub · lucide-icons/lucide",
                license = "ISC",
                category = CreditCategory.APP,
                summaryKey = "Gaya dan geometri ikon vektor minimalis yang diadaptasi ke dalam AegisIcons.kt.",
            ),
        )
    }

    val filtered = remember(selectedFilter, entries) {
        when (selectedFilter) {
            CreditCategory.ALL -> entries
            else -> entries.filter { it.category == selectedFilter }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 560.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column {
            Text(
                text = uiText("Kredit & Lisensi"),
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = uiText("Atribusi proyek open-source & lisensi komponen Aegis."),
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
        }

        // Identity Banner
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.subtle,
            border = BorderStroke(1.dp, colors.borderSoft),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0B1221))
                        .border(1.dp, Color(0x3338BDF8), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    AegisBrandMark(modifier = Modifier.size(26.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Aegis",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        PillTag(
                            text = "by NoxBits · ${moduleVersion.ifBlank { "v1.0.3-alpha" }}",
                            isPositive = false,
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = uiText("Perisai integritas perangkatmu — native, ringan, tanpa kompromi."),
                        color = colors.textSecondary,
                        fontSize = 11.5.sp,
                    )
                }
            }
        }

        // Category Filter Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val filters = listOf(
                CreditCategory.ALL to uiFormat("Semua (%d)", entries.size),
                CreditCategory.MODULE to uiFormat("Modul (%d)", entries.count { it.category == CreditCategory.MODULE }),
                CreditCategory.APP to uiFormat("Aplikasi (%d)", entries.count { it.category == CreditCategory.APP }),
            )
            filters.forEach { (cat, label) ->
                val active = selectedFilter == cat
                Surface(
                    onClick = { selectedFilter = cat },
                    shape = CircleShape,
                    color = if (active) colors.accent else colors.subtle,
                    border = BorderStroke(1.dp, if (active) colors.accent else colors.borderSoft),
                ) {
                    Text(
                        text = label,
                        color = if (active) Color.White else colors.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Expandable Upstream Cards
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            filtered.forEach { item ->
                val expanded = expandedId == item.id
                val licenseBg = when (item.license) {
                    "GPL-3.0" -> colors.warnSoft
                    "Apache-2.0" -> colors.accentSoft
                    else -> colors.okSoft
                }
                val licenseFg = when (item.license) {
                    "GPL-3.0" -> colors.warnText
                    "Apache-2.0" -> colors.accent
                    else -> colors.okText
                }
                Surface(
                    onClick = { expandedId = if (expanded) null else item.id },
                    shape = RoundedCornerShape(16.dp),
                    color = colors.subtle,
                    border = BorderStroke(
                        1.dp,
                        if (expanded) colors.accent.copy(alpha = 0.35f) else colors.borderSoft
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    color = colors.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = item.author,
                                    color = colors.textSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = licenseBg,
                            ) {
                                Text(
                                    text = item.license,
                                    color = licenseFg,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                )
                            }
                        }

                        if (expanded) {
                            HorizontalDivider(color = colors.borderSoft)
                            Text(
                                text = uiText(item.summaryKey),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = item.sourceLabel,
                                    color = colors.textSecondary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                TextButton(
                                    onClick = { activeLicense = item.license },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = uiText("Ringkasan Lisensi"),
                                        color = colors.accent,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    if (activeLicense != null) {
        LicenseSummaryDialog(
            licenseId = activeLicense!!,
            onDismiss = { activeLicense = null },
        )
    }
}

@Composable
private fun LicenseSummaryDialog(
    licenseId: String,
    onDismiss: () -> Unit,
) {
    val colors = LocalAegisColors.current
    val (title, bodyKey) = when (licenseId) {
        "GPL-3.0" -> "GNU General Public License v3.0" to
            "Mengizinkan penggunaan, modifikasi, dan distribusi bebas. Setiap distribusi ulang atau karya turunan wajib mempertahankan atribusi penulis asli, menyertakan teks lisensi GPL-3.0, dan membuka kode sumber modifikasi di bawah lisensi yang sama."
        "Apache-2.0" -> "Apache License 2.0" to
            "Lisensi permisif yang mengizinkan penggunaan komersial, modifikasi, dan distribusi dengan syarat menyertakan pemberitahuan hak cipta serta teks lisensi Apache-2.0. Tidak mewajibkan kode turunan bersifat copyleft."
        else -> "ISC License" to
            "Lisensi permisif minimalis yang mengizinkan penyalinan, modifikasi, dan distribusi ulang untuk keperluan apa pun dengan syarat menyertakan pemberitahuan hak cipta dan izin lisensi."
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.borderSoft),
            tonalElevation = 6.dp,
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PillTag(text = licenseId, isPositive = true)
                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = uiText(bodyKey),
                    color = colors.textSecondary,
                    fontSize = 12.5.sp,
                )
                Button(
                    onClick = onDismiss,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(uiText("Tutup"), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun formatIntervalLabel(sec: Int): String {
    return when {
        sec < 3600 -> uiFormat("%d menit", sec / 60)
        sec % 3600 == 0 -> uiFormat("%d jam", sec / 3600)
        else -> uiFormat("%d mnt", sec / 60)
    }
}

private fun formatIntervalLabelText(sec: Int): String {
    return when {
        sec < 3600 -> translateFormat("%d menit", sec / 60)
        sec % 3600 == 0 -> translateFormat("%d jam", sec / 3600)
        else -> translateFormat("%d mnt", sec / 60)
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx >= 0 && cursor.moveToFirst()) cursor.getString(nameIdx) else null
        }
    } catch (_: Exception) {
        null
    }
}
