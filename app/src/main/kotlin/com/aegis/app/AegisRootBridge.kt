package com.aegis.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.aegis.app.ui.localization.translateFormat
import com.aegis.app.ui.localization.translateText
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.cert.CertificateFactory
import java.security.cert.X509CRL
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.concurrent.thread

object AegisRootBridge {
    private const val MOD_DIR = "/data/adb/modules/tricky_store"
    private const val CFG_DIR = "/data/adb/tricky_store"
    private const val AEGIS_DIR = "/data/adb/tricky_store/aegis"
    private const val DEFAULT_ROOT_TIMEOUT_SEC = 90L

    private val KEY_REGEX = Regex("^[A-Za-z0-9_]+$")

    private val FORCED_PACKAGES = setOf(
        "com.android.vending",
        "com.google.android.gms",
        "com.google.android.gsf",
    )

    fun runRoot(command: String, timeoutSec: Long = DEFAULT_ROOT_TIMEOUT_SEC): ShellResult {
        return try {
            val process = ProcessBuilder("su", "-c", command).start()
            var stdout = ""
            var stderr = ""
            val outThread = thread(start = true, isDaemon = true) {
                stdout = try {
                    process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } catch (_: Exception) {
                    ""
                }
            }
            val errThread = thread(start = true, isDaemon = true) {
                stderr = try {
                    process.errorStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } catch (_: Exception) {
                    ""
                }
            }

            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                outThread.join(500)
                errThread.join(500)
                return ShellResult(
                    124,
                    stdout.trim(),
                    translateText("Perintah root melebihi batas waktu"),
                )
            }
            outThread.join(1000)
            errThread.join(1000)
            ShellResult(process.exitValue(), stdout.trim(), stderr.trim())
        } catch (e: Exception) {
            ShellResult(-1, "", e.message ?: translateText("Gagal menjalankan perintah root"))
        }
    }

    private fun shQuote(value: String): String {
        return "'" + value.replace("'", "'\\''") + "'"
    }

    fun loadFullState(context: Context): AegisUiState {
        val probe = runRoot(
            """
            echo "===ROOT==="
            id -u
            echo "===MOD==="
            [ -f "$MOD_DIR/module.prop" ] && echo "1" || echo "0"
            sed -n 's/^version=//p' "$MOD_DIR/module.prop" 2>/dev/null | head -1
            echo "===CONFIG==="
            if [ -f "$MOD_DIR/aegis_store.sh" ]; then
              sh "$MOD_DIR/aegis_store.sh" dump 2>/dev/null
            elif [ -f "$AEGIS_DIR/config" ]; then
              cat "$AEGIS_DIR/config" 2>/dev/null
            fi
            echo "===STATE==="
            cat "$AEGIS_DIR/state" 2>/dev/null
            echo "===SPOOF==="
            cat "$AEGIS_DIR/spoof.conf" 2>/dev/null
            echo "===STATUS==="
            [ -s "$CFG_DIR/keybox.xml" ] && echo "kb_present=1" || echo "kb_present=0"
            if [ -s "$CFG_DIR/keybox.xml" ] && head -c 4096 "$CFG_DIR/keybox.xml" 2>/dev/null | grep -q "Keybox"; then
              echo "kb_valid=1"
            else
              echo "kb_valid=0"
            fi
            [ -s "$CFG_DIR/keybox.xml" ] && wc -c < "$CFG_DIR/keybox.xml" | tr -d ' ' | sed 's/^/kb_bytes=/'
            if pidof TEESimulator >/dev/null 2>&1 || pidof daemon >/dev/null 2>&1 || pidof TrickyStoreOSS >/dev/null 2>&1; then
              echo "tee_alive=1"
            else
              echo "tee_alive=0"
            fi
            PIF_ACTIVE=""
            for f in "$MOD_DIR/custom.pif.prop" "$MOD_DIR/pif.prop" "$CFG_DIR/custom.pif.prop" "$CFG_DIR/pif.prop"; do
              [ -s "${'$'}f" ] && PIF_ACTIVE="${'$'}f" && break
            done
            if [ -n "${'$'}PIF_ACTIVE" ]; then
              echo "pif_present=1"
              sed -n 's/^MODEL=//p' "${'$'}PIF_ACTIVE" 2>/dev/null | head -1 | sed 's/^/pif_file_model=/'
              sed -n 's/^MANUFACTURER=//p' "${'$'}PIF_ACTIVE" 2>/dev/null | head -1 | sed 's/^/pif_file_man=/'
              sed -n 's/^SECURITY_PATCH=//p' "${'$'}PIF_ACTIVE" 2>/dev/null | head -1 | sed 's/^/pif_patch=/'
            else
              echo "pif_present=0"
            fi
            [ -s "$CFG_DIR/target.txt" ] && grep -cvE '^[[:space:]]*(\[|#|$)' "$CFG_DIR/target.txt" 2>/dev/null | sed 's/^/target_count=/'
            echo "===PACKAGES==="
            cat "$AEGIS_DIR/packages" 2>/dev/null
            echo "===APPSMAP==="
            cat "$AEGIS_DIR/apps.map" 2>/dev/null
            echo "===TARGET==="
            cat "$CFG_DIR/target.txt" 2>/dev/null
            echo "===USERPKGS==="
            pm list packages -3 2>/dev/null | sed 's/^package://'
            echo "===DENYLIST==="
            if command -v magisk >/dev/null 2>&1 && magisk --denylist ls >/dev/null 2>&1; then
              echo "__AVAILABLE__"
              magisk --denylist ls 2>/dev/null
            fi
            """.trimIndent(),
            timeoutSec = 30L,
        )

        val sections = parseSections(probe.stdout)
        val rootGranted = probe.isSuccess && sections["ROOT"]?.trim() == "0"
        val modLines = sections["MOD"]?.lines().orEmpty()
        val moduleInstalled = modLines.getOrNull(0)?.trim() == "1"
        val moduleVersion = modLines.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() } ?: "v1.0.3-alpha"

        val cfgMap = parseKv(sections["CONFIG"].orEmpty())
        val stateMap = parseKv(sections["STATE"].orEmpty())
        val spoofMap = parseKv(sections["SPOOF"].orEmpty())
        val statusMap = parseKv(sections["STATUS"].orEmpty())

        val config = AegisConfig(
            autoFp = cfgMap["auto_fp"] != "0",
            autoKeybox = cfgMap["auto_keybox"] != "0",
            romSpoofBlock = cfgMap["rom_spoof_block"] != "0",
            spoofPatchProps = cfgMap["spoof_patch_props"] == "1",
            forcePatchProps = cfgMap["force_patch_props"] == "1",
            logcatCleanup = cfgMap["logcat_cleanup"] != "0",
            propUnify = cfgMap["prop_unify"] != "0",
            denylistGms = cfgMap["denylist_gms"] != "0",
            autoTarget = cfgMap["auto_target"] != "0",
            hideRomMarkers = cfgMap["hide_rom_markers"] == "1",
            customKeybox = cfgMap["custom_keybox"] == "1",
            customPif = cfgMap["custom_pif"] == "1",
            patchSystem = cfgMap["patch_system"].orEmpty(),
            patchVendor = cfgMap["patch_vendor"].orEmpty(),
            patchBoot = cfgMap["patch_boot"].orEmpty(),
            intervalSec = cfgMap["interval_sec"]?.toIntOrNull()?.coerceAtLeast(60) ?: 3600,
            keyboxUrl = normalizeKeyboxUrl(cfgMap["keybox_url"].orEmpty()),
        )

        val defaultVendingFinger = Build.VERSION.SDK_INT >= 33
        val spoofFlags = AegisSpoofFlags(
            spoofBuild = spoofMap["spoofBuild"]?.let { it == "1" } ?: true,
            spoofProps = spoofMap["spoofProps"]?.let { it == "1" } ?: true,
            spoofProvider = spoofMap["spoofProvider"]?.let { it == "1" } ?: false,
            spoofVendingFinger = spoofMap["spoofVendingFinger"]?.let { it == "1" } ?: defaultVendingFinger,
            spoofSignature = spoofMap["spoofSignature"]?.let { it == "1" } ?: false,
            spoofVendingSdk = spoofMap["spoofVendingSdk"]?.let { it == "1" } ?: false,
        )

        val rawModel = stateMap["pif_model"]?.takeIf { it.isNotBlank() } ?: run {
            val man = statusMap["pif_file_man"].orEmpty().trim()
            val mdl = statusMap["pif_file_model"].orEmpty().trim()
            if (mdl.startsWith(man, ignoreCase = true) || man.isEmpty()) mdl else "$man $mdl".trim()
        }

        val denyListLines = sections["DENYLIST"].orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val denyListAvailable = denyListLines.any { it == "__AVAILABLE__" }
        val denyListPkgs = denyListLines
            .filter { it != "__AVAILABLE__" }
            .map { it.substringBefore('|').trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val status = AegisSystemStatus(
            rootGranted = rootGranted,
            moduleInstalled = moduleInstalled,
            moduleVersion = moduleVersion,
            keyboxPresent = statusMap["kb_present"] == "1",
            keyboxValid = statusMap["kb_valid"] == "1",
            keyboxBytes = statusMap["kb_bytes"]?.toLongOrNull() ?: 0L,
            keyboxName = stateMap["keybox_name"].orEmpty(),
            teeAlive = statusMap["tee_alive"] == "1",
            pifPresent = statusMap["pif_present"] == "1",
            pifName = stateMap["pif_name"].orEmpty(),
            pifModel = rawModel,
            securityPatch = statusMap["pif_patch"].orEmpty(),
            targetCount = statusMap["target_count"]?.toIntOrNull() ?: 0,
            denyListAvailable = denyListAvailable,
            denyListCount = denyListPkgs.size,
        )

        val targetApps = buildTargetAppList(
            context = context,
            autoTarget = config.autoTarget,
            customPackagesRaw = sections["PACKAGES"].orEmpty(),
            appsMapRaw = sections["APPSMAP"].orEmpty(),
            targetTxtRaw = sections["TARGET"].orEmpty(),
            userShellPkgsRaw = sections["USERPKGS"].orEmpty(),
            denyListPkgs = denyListPkgs,
        )

        return AegisUiState(
            isLoading = false,
            isBusy = false,
            config = config,
            spoofFlags = spoofFlags,
            status = status,
            targetApps = targetApps,
        )
    }

    fun setConfigValue(key: String, value: String): ShellResult {
        if (!KEY_REGEX.matches(key)) {
            return ShellResult(1, "", translateText("Kunci konfigurasi tidak valid"))
        }
        val qKey = shQuote(key)
        val qVal = shQuote(value)
        return runRoot(
            """
            k=$qKey
            v=$qVal
            if [ -f "$MOD_DIR/aegis_store.sh" ]; then
              sh "$MOD_DIR/aegis_store.sh" set "${'$'}k" "${'$'}v"
            else
              mkdir -p "$AEGIS_DIR"
              touch "$AEGIS_DIR/config"
              grep -v "^${'$'}k=" "$AEGIS_DIR/config" > "$AEGIS_DIR/config.new" 2>/dev/null
              printf '%s=%s\n' "${'$'}k" "${'$'}v" >> "$AEGIS_DIR/config.new"
              mv -f "$AEGIS_DIR/config.new" "$AEGIS_DIR/config"
            fi
            """.trimIndent()
        )
    }

    fun setSpoofFlag(key: String, enabled: Boolean): ShellResult {
        if (!KEY_REGEX.matches(key)) {
            return ShellResult(1, "", translateText("Kunci spoof tidak valid"))
        }
        val qKey = shQuote(key)
        val qVal = shQuote(if (enabled) "1" else "0")
        return runRoot(
            """
            k=$qKey
            v=$qVal
            mkdir -p "$AEGIS_DIR"
            touch "$AEGIS_DIR/spoof.conf"
            grep -v "^${'$'}k=" "$AEGIS_DIR/spoof.conf" > "$AEGIS_DIR/spoof.conf.new" 2>/dev/null
            printf '%s=%s\n' "${'$'}k" "${'$'}v" >> "$AEGIS_DIR/spoof.conf.new"
            mv -f "$AEGIS_DIR/spoof.conf.new" "$AEGIS_DIR/spoof.conf"
            chmod 600 "$AEGIS_DIR/spoof.conf"
            [ -f "$MOD_DIR/reapply_spoof.sh" ] && sh "$MOD_DIR/reapply_spoof.sh"
            """.trimIndent()
        )
    }

    fun normalizeKeyboxUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return AegisConfig.DEFAULT_KEYBOX_URL
        if (trimmed.contains("3df96d7fefeb5ce699ed518b1b709fa6", ignoreCase = true)) {
            return AegisConfig.DEFAULT_KEYBOX_URL
        }
        val gistPageMatch = Regex("""^https?://gist\.github\.com/([^/]+/[^/?#]+).*""", RegexOption.IGNORE_CASE)
            .matchEntire(trimmed)
        if (gistPageMatch != null) {
            return "https://gist.githubusercontent.com/${gistPageMatch.groupValues[1]}/raw"
        }
        // Strip 40-char pinned commit hash after /raw/ so Gist updates always fetch the latest revision
        return trimmed.replace(Regex("""(/raw)/[0-9a-fA-F]{40}(/|$)"""), "$1$2")
    }

    private fun appendCacheBuster(url: String): String {
        val sep = if (url.contains("?")) "&" else "?"
        return "$url${sep}_cb=${System.currentTimeMillis()}"
    }

    private fun downloadBytesDirect(url: String, connectTimeoutMs: Int = 10_000, readTimeoutMs: Int = 15_000): ByteArray? {
        val candidates = listOf(appendCacheBuster(url), url).distinct()
        for (candidate in candidates) {
            try {
                val conn = (URL(candidate).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    useCaches = false
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
                    setRequestProperty("Pragma", "no-cache")
                    setRequestProperty("User-Agent", "Aegis-Android")
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    val data = conn.inputStream.use { it.readBytes() }
                    conn.disconnect()
                    if (data.isNotEmpty()) return data
                } else {
                    conn.disconnect()
                }
            } catch (_: Exception) {
                // Try next candidate
            }
        }
        return null
    }

    private fun isValidKeyboxXml(xml: String): Boolean {
        val trimmed = xml.trim()
        if (trimmed.isEmpty()) return false
        val head = trimmed.take(4096).lowercase(Locale.US)
        if (head.contains("<!doctype") || head.contains("<html")) return false
        return trimmed.contains("<Keybox") &&
            (trimmed.contains("</Keybox>") || trimmed.contains("<AndroidAttestation"))
    }

    private fun fetchAndInstallAutoKeybox(gistUrl: String): ShellResult {
        val cleanUrl = normalizeKeyboxUrl(gistUrl)
        // Always persist the normalized URL first so shell scripts & future runs use it.
        runRoot("sh \"$MOD_DIR/aegis_store.sh\" set keybox_url ${shQuote(cleanUrl)}", timeoutSec = 15L)

        val directBytes = downloadBytesDirect(cleanUrl, connectTimeoutMs = 12_000, readTimeoutMs = 20_000)
        val directXml = directBytes?.toString(StandardCharsets.UTF_8)?.trim().orEmpty()
        if (isValidKeyboxXml(directXml)) {
            val sentinel = "AEGIS_KB_EOF_${UUID.randomUUID().toString().replace("-", "")}"
            val writeRes = runRoot(
                """
                mkdir -p "$CFG_DIR" "$AEGIS_DIR"
                cat > "$CFG_DIR/keybox.xml.tmp" <<'$sentinel'
$directXml
$sentinel
                if [ ! -s "$CFG_DIR/keybox.xml.tmp" ]; then
                  rm -f "$CFG_DIR/keybox.xml.tmp"
                  echo "Failed to stage keybox.xml" >&2
                  exit 1
                fi
                SHA="sha256sum"
                if ! command -v sha256sum >/dev/null 2>&1; then
                  for b in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox; do
                    [ -x "${'$'}b" ] && SHA="${'$'}b sha256sum" && break
                  done
                fi
                OLD_H=""
                NEW_H=""
                [ -s "$CFG_DIR/keybox.xml" ] && OLD_H=${'$'}(${'$'}SHA < "$CFG_DIR/keybox.xml" 2>/dev/null | awk '{print tolower($1)}')
                NEW_H=${'$'}(${'$'}SHA < "$CFG_DIR/keybox.xml.tmp" 2>/dev/null | awk '{print tolower($1)}')
                if [ -n "${'$'}OLD_H" ] && [ "${'$'}OLD_H" = "${'$'}NEW_H" ]; then
                  rm -f "$CFG_DIR/keybox.xml.tmp"
                  echo "Keybox sudah versi terbaru"
                  exit 0
                fi
                mv -f "$CFG_DIR/keybox.xml.tmp" "$CFG_DIR/keybox.xml" &&
                chmod 600 "$CFG_DIR/keybox.xml" &&
                ( . "$MOD_DIR/attest.sh" 2>/dev/null && command -v attest_notify >/dev/null 2>&1 && attest_notify ) >/dev/null 2>&1
                ( . "$MOD_DIR/aegis_store.sh" 2>/dev/null && ag_killpi ) >/dev/null 2>&1
                echo "Keybox diperbarui dari Gist"
                exit 0
                """.trimIndent(),
                timeoutSec = 30L,
            )
            if (writeRes.isSuccess) return writeRes
        }

        // Fallback to module shell fetcher with normalized URL + cache-buster
        val fetchUrl = appendCacheBuster(cleanUrl)
        return runRoot(
            """
            MODPATH="$MOD_DIR"
            CONFIG_DIR="$CFG_DIR"
            export MODPATH CONFIG_DIR
            KEYBOX_URL=${shQuote(fetchUrl)} sh "$MOD_DIR/keybox_fetch.sh"
            rc=$?
            if [ "${'$'}rc" != "0" ] && [ "${'$'}rc" != "2" ]; then
              KEYBOX_URL=${shQuote(cleanUrl)} sh "$MOD_DIR/keybox_fetch.sh"
              rc=$?
            fi
            if [ "${'$'}rc" = "0" ] || [ "${'$'}rc" = "2" ]; then
              ( . "$MOD_DIR/aegis_store.sh" 2>/dev/null && ag_killpi ) >/dev/null 2>&1
              exit 0
            fi
            exit 1
            """.trimIndent(),
            timeoutSec = 90L,
        )
    }

    fun syncKeyboxAndFingerprint(): ShellResult {
        val cfgProbe = runRoot(
            """
            . "$MOD_DIR/aegis_store.sh" 2>/dev/null
            echo "custom_keybox=${'$'}(ag_get custom_keybox 2>/dev/null)"
            echo "keybox_url=${'$'}(ag_get keybox_url 2>/dev/null)"
            """.trimIndent(),
            timeoutSec = 15L,
        )
        val cfgKv = parseKv(cfgProbe.stdout)
        val isCustomKb = cfgKv["custom_keybox"] == "1"
        val kbUrl = normalizeKeyboxUrl(cfgKv["keybox_url"].orEmpty())

        var kbOk = true
        if (!isCustomKb) {
            kbOk = fetchAndInstallAutoKeybox(kbUrl).isSuccess
        }

        val fpRes = runRoot(
            """
            MODPATH="$MOD_DIR"
            CONFIG_DIR="$CFG_DIR"
            export MODPATH CONFIG_DIR
            . "$MOD_DIR/aegis_store.sh" 2>/dev/null
            rc=0
            if ! ag_on custom_pif; then
              fp_ok=0
              if [ -f "$MOD_DIR/engine.sh" ]; then
                . "$MOD_DIR/engine.sh"
                engine_autopif && fp_ok=1
              fi
              if [ "${'$'}fp_ok" = "0" ]; then
                rc=1
              fi
            fi
            [ -f "$MOD_DIR/sync_patch.sh" ] && sh "$MOD_DIR/sync_patch.sh"
            [ -f "$MOD_DIR/reapply_spoof.sh" ] && sh "$MOD_DIR/reapply_spoof.sh"
            echo "Sinkronisasi selesai"
            exit ${'$'}rc
            """.trimIndent(),
            timeoutSec = 180L,
        )
        return if (kbOk && fpRes.isSuccess) {
            fpRes
        } else {
            ShellResult(1, fpRes.stdout, fpRes.stderr.ifBlank { translateText("Gagal menyinkronkan keybox dari Gist") })
        }
    }

    fun runModuleAction(): ShellResult {
        val cfgProbe = runRoot("sh \"$MOD_DIR/aegis_store.sh\" get keybox_url 2>/dev/null", timeoutSec = 10L)
        val normalizedUrl = normalizeKeyboxUrl(cfgProbe.stdout)
        runRoot("sh \"$MOD_DIR/aegis_store.sh\" set keybox_url ${shQuote(normalizedUrl)}", timeoutSec = 10L)
        return runRoot("AG_FAST=1 KEYBOX_URL=${shQuote(appendCacheBuster(normalizedUrl))} sh ${shQuote("$MOD_DIR/action.sh")}", timeoutSec = 180L)
    }

    fun collectLogs(): ShellResult {
        return runRoot("sh ${shQuote("$MOD_DIR/collect_logs.sh")}", timeoutSec = 60L)
    }

    fun resetToDefaults(): ShellResult {
        return runRoot("sh ${shQuote("$MOD_DIR/reset_defaults.sh")}", timeoutSec = 60L)
    }

    // --- Backup & Restore Configuration ---
    fun exportBackup(): ShellResult {
        return runRoot(
            """
            STAMP=$(date +%Y%m%d-%H%M%S 2>/dev/null)
            OUT="/sdcard/Download/Aegis-backup-${'$'}{STAMP:-latest}.tar.gz"
            STAGE="/data/local/tmp/aegis_bk_${'$'}${'$'}"
            rm -rf "${'$'}STAGE"
            mkdir -p "${'$'}STAGE/aegis" /sdcard/Download 2>/dev/null
            COUNT=0
            for f in config spoof.conf apps.map packages imported; do
              if [ -f "$AEGIS_DIR/${'$'}f" ]; then
                cp -f "$AEGIS_DIR/${'$'}f" "${'$'}STAGE/aegis/${'$'}f" && COUNT=$((COUNT + 1))
              fi
            done
            for f in keybox.xml custom.pif.prop; do
              if [ -f "$CFG_DIR/${'$'}f" ]; then
                cp -f "$CFG_DIR/${'$'}f" "${'$'}STAGE/${'$'}f" && COUNT=$((COUNT + 1))
              fi
            done
            if [ "${'$'}COUNT" -eq 0 ]; then
              rm -rf "${'$'}STAGE"
              echo "No Aegis configuration files found to back up" >&2
              exit 1
            fi
            if tar -czf "${'$'}OUT" -C "${'$'}STAGE" . 2>/dev/null && [ -s "${'$'}OUT" ]; then
              chmod 664 "${'$'}OUT" 2>/dev/null
              rm -rf "${'$'}STAGE"
              echo "${'$'}OUT"
              exit 0
            else
              rm -rf "${'$'}STAGE" "${'$'}OUT" 2>/dev/null
              echo "Failed to create backup archive" >&2
              exit 1
            fi
            """.trimIndent(),
            timeoutSec = 60L,
        )
    }

    fun restoreBackupFromUri(context: Context, uri: Uri): ShellResult {
        val tempFile = File(context.cacheDir, "aegis_restore_${UUID.randomUUID()}.tar.gz")
        return try {
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
                true
            } ?: false
            if (!copied || tempFile.length() == 0L) {
                return ShellResult(1, "", translateText("Gagal membaca berkas cadangan"))
            }
            runRoot(
                """
                SRC=${shQuote(tempFile.absolutePath)}
                STAGE="/data/local/tmp/aegis_rs_${'$'}${'$'}"
                rm -rf "${'$'}STAGE"
                mkdir -p "${'$'}STAGE" "$CFG_DIR" "$AEGIS_DIR" 2>/dev/null
                if ! tar -xzf "${'$'}SRC" -C "${'$'}STAGE" 2>/dev/null; then
                  rm -rf "${'$'}STAGE"
                  echo "Invalid or corrupted backup archive" >&2
                  exit 1
                fi
                RESTORED=0
                for f in config spoof.conf apps.map packages imported; do
                  if [ -f "${'$'}STAGE/aegis/${'$'}f" ]; then
                    cp -f "${'$'}STAGE/aegis/${'$'}f" "$AEGIS_DIR/${'$'}f" && chmod 600 "$AEGIS_DIR/${'$'}f"
                    RESTORED=$((RESTORED + 1))
                  fi
                done
                for f in keybox.xml custom.pif.prop; do
                  if [ -f "${'$'}STAGE/${'$'}f" ]; then
                    cp -f "${'$'}STAGE/${'$'}f" "$CFG_DIR/${'$'}f" && chmod 600 "$CFG_DIR/${'$'}f"
                    RESTORED=$((RESTORED + 1))
                  fi
                done
                rm -rf "${'$'}STAGE"
                if [ "${'$'}RESTORED" -eq 0 ]; then
                  echo "No valid Aegis files found inside archive" >&2
                  exit 1
                fi
                MODPATH="$MOD_DIR"
                CONFIG_DIR="$CFG_DIR"
                export MODPATH CONFIG_DIR
                [ -f "$MOD_DIR/aegis_store.sh" ] && . "$MOD_DIR/aegis_store.sh" && ag_seed
                if [ -s "$CFG_DIR/custom.pif.prop" ] && grep -q '^custom_pif=1' "$AEGIS_DIR/config" 2>/dev/null; then
                  [ -f "$MOD_DIR/engine.sh" ] && . "$MOD_DIR/engine.sh" && engine_install_pif "$CFG_DIR/custom.pif.prop" >/dev/null 2>&1
                fi
                [ -f "$MOD_DIR/sync_patch.sh" ] && sh "$MOD_DIR/sync_patch.sh" boot >/dev/null 2>&1
                [ -f "$MOD_DIR/reapply_spoof.sh" ] && sh "$MOD_DIR/reapply_spoof.sh" >/dev/null 2>&1
                [ -f "$MOD_DIR/build_target_txt.sh" ] && sh "$MOD_DIR/build_target_txt.sh" "$CFG_DIR/target.txt" >/dev/null 2>&1
                command -v ag_killpi >/dev/null 2>&1 && ag_killpi >/dev/null 2>&1
                echo "Restored ${'$'}RESTORED file(s)"
                exit 0
                """.trimIndent(),
                timeoutSec = 90L,
            )
        } catch (e: Exception) {
            ShellResult(1, "", e.message ?: translateText("Gagal memulihkan cadangan"))
        } finally {
            tempFile.delete()
        }
    }

    // --- Manual & Auto Keybox Management ---
    fun importManualKeyboxXml(context: Context, xmlContent: String, displayName: String): ShellResult {
        val trimmed = xmlContent.trim()
        val hasValidStructure = trimmed.contains("<Keybox") &&
            (trimmed.contains("</Keybox>") || trimmed.contains("<AndroidAttestation"))
        if (!hasValidStructure) {
            return ShellResult(1, "", translateText("Konten XML tidak valid (tag Keybox tidak ditemukan)"))
        }
        val tempFile = File(context.cacheDir, "manual_kb_${UUID.randomUUID()}.xml")
        return try {
            tempFile.writeText(trimmed, StandardCharsets.UTF_8)
            val safeName = File(displayName.ifBlank { "manual-keybox.xml" }).name
                .ifBlank { "manual-keybox.xml" }
            runRoot(
                """
                mkdir -p "$CFG_DIR" "$AEGIS_DIR"
                cp -f ${shQuote(tempFile.absolutePath)} "$CFG_DIR/keybox.xml.tmp" &&
                mv -f "$CFG_DIR/keybox.xml.tmp" "$CFG_DIR/keybox.xml" &&
                chmod 600 "$CFG_DIR/keybox.xml" &&
                sh "$MOD_DIR/aegis_store.sh" set custom_keybox 1 &&
                sh "$MOD_DIR/aegis_store.sh" set auto_keybox 0 &&
                sh "$MOD_DIR/aegis_store.sh" state-set keybox_name ${shQuote(safeName)} &&
                sh "$MOD_DIR/aegis_store.sh" state-del kb_name &&
                ( . "$MOD_DIR/attest.sh" 2>/dev/null && command -v attest_notify >/dev/null 2>&1 && attest_notify ) >/dev/null 2>&1
                ( . "$MOD_DIR/aegis_store.sh" 2>/dev/null && ag_killpi ) >/dev/null 2>&1
                echo "Keybox manual diterapkan ($safeName)"
                """.trimIndent()
            )
        } finally {
            tempFile.delete()
        }
    }

    fun importKeyboxFromUri(context: Context, uri: Uri, displayName: String): ShellResult {
        return try {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader(StandardCharsets.UTF_8)?.use {
                it.readText()
            } ?: return ShellResult(1, "", translateText("Gagal membaca berkas XML"))
            importManualKeyboxXml(context, text, displayName)
        } catch (e: Exception) {
            ShellResult(1, "", e.message ?: translateText("Gagal membuka berkas"))
        }
    }

    fun switchToAutoKeybox(gistUrl: String): ShellResult {
        val cleanUrl = normalizeKeyboxUrl(gistUrl)
        runRoot(
            """
            sh "$MOD_DIR/aegis_store.sh" set keybox_url ${shQuote(cleanUrl)}
            sh "$MOD_DIR/aegis_store.sh" set custom_keybox 0
            sh "$MOD_DIR/aegis_store.sh" set auto_keybox 1
            sh "$MOD_DIR/aegis_store.sh" state-del keybox_name
            sh "$MOD_DIR/aegis_store.sh" state-del kb_name
            """.trimIndent(),
            timeoutSec = 20L,
        )
        val fetchRes = fetchAndInstallAutoKeybox(cleanUrl)
        return if (fetchRes.isSuccess) {
            ShellResult(0, translateText("Mode Keybox Otomatis aktif"), "")
        } else {
            ShellResult(1, fetchRes.stdout, fetchRes.stderr.ifBlank { translateText("Gagal mengunduh keybox dari Gist") })
        }
    }

    // --- Manual & Auto Fingerprint (pif.json / pif.prop) Management ---
    fun importManualPifContent(context: Context, rawContent: String, fileName: String): ShellResult {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) {
            return ShellResult(1, "", translateText("Konten fingerprint kosong"))
        }
        val baseLeaf = File(fileName).name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
        val normalizedName = when {
            baseLeaf.endsWith(".json", ignoreCase = true) || trimmed.startsWith("{") ->
                if (baseLeaf.isBlank()) "manual.pif.json" else if (baseLeaf.endsWith(".json", ignoreCase = true)) baseLeaf else "$baseLeaf.json"
            baseLeaf.endsWith(".prop", ignoreCase = true) -> baseLeaf
            else -> if (baseLeaf.isBlank()) "manual.pif.prop" else "$baseLeaf.prop"
        }
        val tempDir = File(context.cacheDir, "pif_import_${UUID.randomUUID()}").apply { mkdirs() }
        val tempFile = File(tempDir, normalizedName)
        return try {
            tempFile.writeText(trimmed, StandardCharsets.UTF_8)
            runRoot("sh ${shQuote("$MOD_DIR/import_pif.sh")} ${shQuote(tempFile.absolutePath)}")
        } finally {
            tempFile.delete()
            tempDir.delete()
        }
    }

    fun importPifFromUri(context: Context, uri: Uri, displayName: String): ShellResult {
        return try {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader(StandardCharsets.UTF_8)?.use {
                it.readText()
            } ?: return ShellResult(1, "", translateText("Gagal membaca berkas PIF"))
            importManualPifContent(context, text, displayName)
        } catch (e: Exception) {
            ShellResult(1, "", e.message ?: translateText("Gagal membuka berkas"))
        }
    }

    fun switchToAutoFingerprint(): ShellResult {
        return runRoot(
            """
            MODPATH="$MOD_DIR"
            CONFIG_DIR="$CFG_DIR"
            export MODPATH CONFIG_DIR
            sh "$MOD_DIR/aegis_store.sh" set custom_pif 0
            sh "$MOD_DIR/aegis_store.sh" set auto_fp 1
            sh "$MOD_DIR/aegis_store.sh" state-del pif_name
            sh "$MOD_DIR/aegis_store.sh" state-del pif_model
            rm -f "$CFG_DIR/custom.pif.prop" 2>/dev/null
            fp_ok=0
            if [ -f "$MOD_DIR/engine.sh" ]; then
              . "$MOD_DIR/engine.sh"
              if engine_autopif; then
                fp_ok=1
              fi
            fi
            [ -f "$MOD_DIR/sync_patch.sh" ] && sh "$MOD_DIR/sync_patch.sh"
            [ -f "$MOD_DIR/reapply_spoof.sh" ] && sh "$MOD_DIR/reapply_spoof.sh"
            if [ "${'$'}fp_ok" = "1" ]; then
              echo "Mode Fingerprint Otomatis aktif (autopif4)"
              exit 0
            else
              echo "Mode Fingerprint Otomatis aktif, namun fetch autopif4 gagal" >&2
              exit 1
            fi
            """.trimIndent(),
            timeoutSec = 180L,
        )
    }

    private fun parseBetaCacheOutput(stdout: String): BetaCanaryCache {
        var updatedAt = ""
        val items = mutableListOf<BetaCanaryItem>()
        stdout.lines().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("UPDATED_AT=")) {
                updatedAt = line.substringAfter("UPDATED_AT=").trim()
                return@forEach
            }
            if (line.startsWith("ERR:")) return@forEach
            val parts = line.split('\t')
            val code = parts.getOrNull(0)?.trim().orEmpty()
            if (code.isNotEmpty()) {
                items.add(
                    BetaCanaryItem(
                        codename = code,
                        model = parts.getOrNull(1)?.trim().orEmpty(),
                        securityPatch = parts.getOrNull(2)?.trim().orEmpty(),
                        buildId = parts.getOrNull(3)?.trim().orEmpty(),
                    )
                )
            }
        }
        return BetaCanaryCache(updatedAt = updatedAt, items = items)
    }

    fun loadCachedBetaDevices(): BetaCanaryCache {
        val res = runRoot("sh ${shQuote("$MOD_DIR/beta_pif.sh")} list", timeoutSec = 20L)
        if (!res.isSuccess || res.stdout.isBlank()) return BetaCanaryCache()
        return parseBetaCacheOutput(res.stdout)
    }

    fun refreshBetaDevices(): Pair<ShellResult, BetaCanaryCache> {
        val res = runRoot("sh ${shQuote("$MOD_DIR/beta_pif.sh")} refresh", timeoutSec = 180L)
        val cache = if (res.isSuccess) parseBetaCacheOutput(res.stdout) else loadCachedBetaDevices()
        return res to cache
    }

    fun applyBetaDevice(codename: String): ShellResult {
        return runRoot("sh ${shQuote("$MOD_DIR/beta_pif.sh")} get ${shQuote(codename)}", timeoutSec = 45L)
    }

    // --- Target App Management ---
    fun toggleTargetApp(pkg: String, enable: Boolean, isSystemApp: Boolean): ShellResult {
        val qPkg = shQuote(pkg)
        val mapSpec = if (enable) "-|auto" else "off"
        val pkgAction = if (enable && isSystemApp) {
            """
            touch "$AEGIS_DIR/packages"
            grep -Fxq $qPkg "$AEGIS_DIR/packages" 2>/dev/null || echo $qPkg >> "$AEGIS_DIR/packages"
            """.trimIndent()
        } else if (!enable) {
            """
            if [ -f "$AEGIS_DIR/packages" ]; then
              grep -Fxv $qPkg "$AEGIS_DIR/packages" > "$AEGIS_DIR/packages.new" 2>/dev/null || :
              mv -f "$AEGIS_DIR/packages.new" "$AEGIS_DIR/packages"
            fi
            """.trimIndent()
        } else {
            ""
        }

        return runRoot(
            """
            mkdir -p "$AEGIS_DIR"
            touch "$AEGIS_DIR/apps.map"
            awk -F'\t' -v p=$qPkg '$1 != p { print }' "$AEGIS_DIR/apps.map" > "$AEGIS_DIR/apps.map.new" 2>/dev/null
            printf '%s\t%s\n' $qPkg ${shQuote(mapSpec)} >> "$AEGIS_DIR/apps.map.new"
            mv -f "$AEGIS_DIR/apps.map.new" "$AEGIS_DIR/apps.map"
            $pkgAction
            [ -f "$MOD_DIR/build_target_txt.sh" ] && sh "$MOD_DIR/build_target_txt.sh" "$CFG_DIR/target.txt"
            """.trimIndent()
        )
    }

    fun setAppIsolation(
        pkg: String,
        enableTarget: Boolean,
        mode: String,
        enableDenyList: Boolean?,
        isSystemApp: Boolean,
    ): ShellResult {
        val qPkg = shQuote(pkg)
        val safeMode = when (mode) {
            "gen", "hack" -> mode
            else -> "auto"
        }
        val mapSpec = if (enableTarget) "-|$safeMode" else "off"
        val pkgAction = if (enableTarget && isSystemApp) {
            """
            touch "$AEGIS_DIR/packages"
            grep -Fxq $qPkg "$AEGIS_DIR/packages" 2>/dev/null || echo $qPkg >> "$AEGIS_DIR/packages"
            """.trimIndent()
        } else if (!enableTarget) {
            """
            if [ -f "$AEGIS_DIR/packages" ]; then
              grep -Fxv $qPkg "$AEGIS_DIR/packages" > "$AEGIS_DIR/packages.new" 2>/dev/null || :
              mv -f "$AEGIS_DIR/packages.new" "$AEGIS_DIR/packages"
            fi
            """.trimIndent()
        } else {
            ""
        }
        val denyAction = when (enableDenyList) {
            true -> """
                if command -v magisk >/dev/null 2>&1; then
                  magisk --denylist add $qPkg >/dev/null 2>&1 || true
                fi
            """.trimIndent()
            false -> """
                if command -v magisk >/dev/null 2>&1; then
                  magisk --denylist rm $qPkg >/dev/null 2>&1 || true
                fi
            """.trimIndent()
            null -> ""
        }

        return runRoot(
            """
            mkdir -p "$AEGIS_DIR"
            touch "$AEGIS_DIR/apps.map"
            awk -F'\t' -v p=$qPkg '$1 != p { print }' "$AEGIS_DIR/apps.map" > "$AEGIS_DIR/apps.map.new" 2>/dev/null
            printf '%s\t%s\n' $qPkg ${shQuote(mapSpec)} >> "$AEGIS_DIR/apps.map.new"
            mv -f "$AEGIS_DIR/apps.map.new" "$AEGIS_DIR/apps.map"
            $pkgAction
            [ -f "$MOD_DIR/build_target_txt.sh" ] && sh "$MOD_DIR/build_target_txt.sh" "$CFG_DIR/target.txt"
            $denyAction
            """.trimIndent()
        )
    }

    private fun buildTargetAppList(
        context: Context,
        autoTarget: Boolean,
        customPackagesRaw: String,
        appsMapRaw: String,
        targetTxtRaw: String,
        userShellPkgsRaw: String,
        denyListPkgs: Set<String> = emptySet(),
    ): List<TargetAppItem> {
        val pm = context.packageManager
        val installedByPm = try {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        } catch (_: Exception) {
            emptyList()
        }

        val customPkgs = customPackagesRaw.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val mapEntries = mutableMapOf<String, String>()
        appsMapRaw.lines().forEach { line ->
            val tabIdx = line.indexOf('\t')
            if (tabIdx > 0) {
                mapEntries[line.substring(0, tabIdx).trim()] = line.substring(tabIdx + 1).trim()
            }
        }
        val activeTargetModes = mutableMapOf<String, String>()
        targetTxtRaw.lines().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("[") || line.startsWith("#")) return@forEach
            when {
                line.endsWith("!") -> activeTargetModes[line.dropLast(1)] = "gen"
                line.endsWith("?") -> activeTargetModes[line.dropLast(1)] = "hack"
                else -> activeTargetModes[line] = "auto"
            }
        }

        val pmMap = installedByPm.associateBy { it.packageName }
        val userShellPkgs = userShellPkgsRaw.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()

        val candidatePkgs = LinkedHashSet<String>()
        installedByPm.forEach { candidatePkgs.add(it.packageName) }
        userShellPkgs.forEach { candidatePkgs.add(it) }
        FORCED_PACKAGES.forEach { candidatePkgs.add(it) }
        customPkgs.forEach { candidatePkgs.add(it) }
        mapEntries.keys.forEach { candidatePkgs.add(it) }
        activeTargetModes.keys.forEach { candidatePkgs.add(it) }
        denyListPkgs.forEach { candidatePkgs.add(it) }

        val items = mutableListOf<TargetAppItem>()
        for (pkg in candidatePkgs) {
            if (pkg == context.packageName) continue
            val appInfo = pmMap[pkg]
            val isSys = appInfo?.let { (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 } ?: false
            val isForced = pkg in FORCED_PACKAGES
            val mapSpec = mapEntries[pkg]
            val isUserPkg = pkg in userShellPkgs || (!isSys && appInfo != null)
            val inDeny = pkg in denyListPkgs

            if (isSys && !isForced && !inDeny && pkg !in customPkgs && mapSpec == null && pkg !in activeTargetModes) {
                continue
            }

            if (!isForced && !isUserPkg && !inDeny && pkg !in customPkgs && mapSpec == null && pkg !in activeTargetModes) {
                continue
            }

            val enabled = when {
                isForced -> true
                mapSpec == "off" -> false
                mapSpec != null -> true
                pkg in activeTargetModes -> true
                autoTarget -> true
                else -> false
            }

            val resolvedName = resolveReadableAppName(context, pkg, appInfo)

            items.add(
                TargetAppItem(
                    packageName = pkg,
                    appName = resolvedName,
                    isSystemApp = isSys,
                    isForcedCore = isForced,
                    enabled = enabled,
                    mode = activeTargetModes[pkg] ?: if (isForced) "gen" else "auto",
                    inDenyList = inDeny,
                )
            )
        }

        return items.sortedWith(
            compareByDescending<TargetAppItem> { it.isForcedCore }
                .thenByDescending { it.enabled }
                .thenBy { it.appName.lowercase() }
        )
    }

    private fun resolveReadableAppName(
        context: Context,
        pkg: String,
        appInfo: ApplicationInfo?,
    ): String {
        if (appInfo != null) {
            val fromPm = try {
                context.packageManager.getApplicationLabel(appInfo).toString().trim()
            } catch (_: Exception) {
                ""
            }
            if (fromPm.isNotEmpty() && fromPm != pkg) {
                return fromPm
            }
        }
        val knownNames = mapOf(
            "com.google.android.gms" to translateText("Layanan Google Play"),
            "com.android.vending" to "Google Play Store",
            "com.google.android.gsf" to translateText("Framework Layanan Google"),
            "com.google.android.apps.bard" to "Gemini",
            "com.openai.chatgpt" to "ChatGPT",
            "com.anthropic.claude" to "Claude",
            "com.pinterest" to "Pinterest",
            "com.tyron.code" to "CodeAssist",
        )
        knownNames[pkg]?.let { return it }

        val lastSegment = pkg.substringAfterLast('.').replace('_', ' ').replace('-', ' ').trim()
        return if (lastSegment.isNotEmpty()) {
            lastSegment.replaceFirstChar { it.uppercase() }
        } else {
            pkg
        }
    }

    // --- Stage 2: Keybox Revocation Checker & Vault ---
    private const val VAULT_DIR = "/data/adb/tricky_store/aegis/vault"
    private const val GOOGLE_REVOCATION_URL = "https://android.googleapis.com/attestation/status"

    private val KNOWN_GOOGLE_HW_ROOT_SERIALS = setOf(
        "f92009e853b6b045",
        "c8a2e9bccf597c2fb6dc4bbad2eed2cf",
        "e8fa196314d2fa18",
    )

    private val KNOWN_AOSP_SW_ROOT_SERIALS = setOf(
        "a2059ed10e435b57",
        "ff94d9dd9f07c80c",
    )

    private data class ParsedKeyBlock(
        val algorithm: String,
        val hasPrivateKey: Boolean,
        val certificates: List<X509Certificate>,
    )

    private fun fetchUrlBytesWithRootFallback(url: String): ByteArray? {
        val directUrls = buildList {
            if (url.startsWith("http://", ignoreCase = true)) {
                add("https://" + url.removePrefix("http://"))
            }
            add(url)
        }.distinct()

        for (candidate in directUrls) {
            val bytes = downloadBytesDirect(candidate, connectTimeoutMs = 8_000, readTimeoutMs = 12_000)
            if (bytes != null && bytes.isNotEmpty()) return bytes
        }

        // Root shell fallback (also handles cleartext http:// CRLs if HTTPS upgrade fails)
        val qUrl = shQuote(url)
        val res = runRoot(
            """
            ABI=""
            case "${'$'}(uname -m)" in
              aarch64) ABI=arm64-v8a ;;
              armv7*|armv8l) ABI=armeabi-v7a ;;
            esac
            TMP="/data/local/tmp/aegis_dl_${'$'}${'$'}"
            rm -f "${'$'}TMP"
            if [ -n "${'$'}ABI" ] && [ -x "$MOD_DIR/bin/${'$'}ABI/agfetch" ]; then
              "$MOD_DIR/bin/${'$'}ABI/agfetch" -T 15 -o "${'$'}TMP" $qUrl 2>/dev/null
            elif command -v curl >/dev/null 2>&1; then
              curl -fsSL -H "Cache-Control: no-cache" --connect-timeout 10 --max-time 15 -o "${'$'}TMP" $qUrl 2>/dev/null
            elif command -v wget >/dev/null 2>&1; then
              wget -q -T 15 -O "${'$'}TMP" $qUrl 2>/dev/null
            fi
            if [ -s "${'$'}TMP" ]; then
              base64 "${'$'}TMP" 2>/dev/null | tr -d '\r\n'
            fi
            rm -f "${'$'}TMP"
            """.trimIndent(),
            timeoutSec = 25L,
        )
        if (res.isSuccess && res.stdout.isNotBlank()) {
            return try {
                Base64.decode(res.stdout, Base64.DEFAULT)
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun fetchRevocationEntries(): JSONObject? {
        val bytes = fetchUrlBytesWithRootFallback(GOOGLE_REVOCATION_URL) ?: return null
        val body = bytes.toString(StandardCharsets.UTF_8).trim()
        if (!body.startsWith("{")) return null
        return try {
            JSONObject(body).optJSONObject("entries")
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizePemBlock(rawPem: String): String {
        return rawPem.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun parsePemCertificate(certFactory: CertificateFactory, rawPem: String): X509Certificate? {
        val normalized = normalizePemBlock(rawPem)
        if (!normalized.contains("BEGIN CERTIFICATE")) return null
        return try {
            certFactory.generateCertificate(
                ByteArrayInputStream(normalized.toByteArray(StandardCharsets.UTF_8))
            ) as? X509Certificate
        } catch (_: Exception) {
            null
        }
    }

    private fun extractKeyBlocks(xmlContent: String, certFactory: CertificateFactory): List<ParsedKeyBlock> {
        val blocks = mutableListOf<ParsedKeyBlock>()
        try {
            val dbf = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
            }
            val doc = dbf.newDocumentBuilder().parse(
                ByteArrayInputStream(xmlContent.trim().toByteArray(StandardCharsets.UTF_8))
            )
            val keyNodes = doc.getElementsByTagName("Key")
            for (i in 0 until keyNodes.length) {
                val keyEl = keyNodes.item(i) as? Element ?: continue
                val algo = keyEl.getAttribute("algorithm").trim().lowercase(Locale.US)
                val privNodes = keyEl.getElementsByTagName("PrivateKey")
                val hasPriv = (0 until privNodes.length).any { idx ->
                    val txt = privNodes.item(idx)?.textContent.orEmpty()
                    txt.contains("BEGIN") && txt.contains("PRIVATE KEY")
                }
                val certNodes = keyEl.getElementsByTagName("Certificate")
                val certs = mutableListOf<X509Certificate>()
                for (c in 0 until certNodes.length) {
                    val raw = certNodes.item(c)?.textContent.orEmpty()
                    parsePemCertificate(certFactory, raw)?.let { certs.add(it) }
                }
                if (algo.isNotEmpty() || certs.isNotEmpty()) {
                    blocks.add(ParsedKeyBlock(algo, hasPriv, certs))
                }
            }
        } catch (_: Exception) {
            // Fall back to regex parsing below
        }

        if (blocks.isNotEmpty()) return blocks

        val pemRegex = Regex(
            """-----BEGIN CERTIFICATE-----[\s\S]*?-----END CERTIFICATE-----""",
            RegexOption.MULTILINE,
        )
        val fallbackCerts = pemRegex.findAll(xmlContent)
            .mapNotNull { parsePemCertificate(certFactory, it.value) }
            .toList()
        if (fallbackCerts.isNotEmpty()) {
            val inferredAlgo = when {
                Regex("""algorithm\s*=\s*"(ecdsa|ec)"""", RegexOption.IGNORE_CASE).containsMatchIn(xmlContent) -> "ecdsa"
                Regex("""algorithm\s*=\s*"rsa"""", RegexOption.IGNORE_CASE).containsMatchIn(xmlContent) -> "rsa"
                else -> "unknown"
            }
            blocks.add(
                ParsedKeyBlock(
                    algorithm = inferredAlgo,
                    hasPrivateKey = xmlContent.contains("PRIVATE KEY"),
                    certificates = fallbackCerts,
                )
            )
        }
        return blocks
    }

    private fun extractCrlUrls(cert: X509Certificate): List<String> {
        val extBytes = cert.getExtensionValue("2.5.29.31") ?: return emptyList()
        val latin1 = String(extBytes, StandardCharsets.ISO_8859_1)
        val urlRegex = Regex("""https?://[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+""")
        return urlRegex.findAll(latin1)
            .map { it.value.trimEnd('.', ',', ';', ')', ']') }
            .filter { it.length > 10 }
            .distinct()
            .toList()
    }

    private fun fetchX509Crl(url: String, certFactory: CertificateFactory): X509CRL? {
        val bytes = fetchUrlBytesWithRootFallback(url) ?: return null
        return try {
            certFactory.generateCRL(ByteArrayInputStream(bytes)) as? X509CRL
        } catch (_: Exception) {
            null
        }
    }

    private fun classifyRootCertificate(chain: List<X509Certificate>): Pair<String, Boolean> {
        val root = chain.lastOrNull() ?: return "" to false
        val rootSubj = root.subjectX500Principal.name
        val allSubjects = chain.joinToString(" | ") { it.subjectX500Principal.name }
        val rootSerial = root.serialNumber.toString(16).lowercase(Locale.US)

        if (rootSerial in KNOWN_AOSP_SW_ROOT_SERIALS ||
            allSubjects.contains("Software Attestation", ignoreCase = true)
        ) {
            return "AOSP Software" to true
        }

        if (rootSubj.contains("Key Attestation CA", ignoreCase = true) &&
            rootSubj.contains("Google LLC", ignoreCase = true)
        ) {
            return "Google RKP (CA1)" to false
        }

        if (rootSerial in KNOWN_GOOGLE_HW_ROOT_SERIALS ||
            rootSubj.contains("f92009e853b6b045", ignoreCase = true) ||
            rootSubj.contains("c8a2e9bccf597c2fb6dc4bbad2eed2cf", ignoreCase = true) ||
            rootSubj.contains("66393230303965383533623662303435", ignoreCase = true) ||
            (rootSubj.contains("Google", ignoreCase = true) &&
                allSubjects.contains("TEE", ignoreCase = true))
        ) {
            return "Google Hardware" to false
        }

        return "Custom / Unverified" to false
    }

    private fun lookupGoogleStatusRevocation(
        cert: X509Certificate,
        revocationEntries: JSONObject,
    ): String? {
        val hex = cert.serialNumber.toString(16).lowercase(Locale.US)
        val hexEven = if (hex.length % 2 == 1) "0$hex" else hex
        val dec = cert.serialNumber.toString(10)
        val candidates = listOf(hex, hexEven, dec).distinct()
        for (key in candidates) {
            if (!revocationEntries.has(key)) continue
            val entry = revocationEntries.optJSONObject(key)
            val status = entry?.optString("status", "REVOKED")?.uppercase(Locale.US).orEmpty()
            if (status.isBlank() || status == "REVOKED" || status == "SUSPENDED") {
                val reason = entry?.optString("reason", "").orEmpty()
                return if (reason.isNotBlank()) "$hex ($reason)" else hex
            }
        }
        return null
    }

    private fun parseKeyboxXmlContent(
        xmlContent: String,
        displayName: String,
        revocationEntries: JSONObject?,
        checkedOnline: Boolean,
    ): KeyboxInspection {
        val now = Date()
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        if (xmlContent.isBlank() || !xmlContent.contains("Keybox")) {
            return KeyboxInspection(
                keyboxName = displayName,
                revocationState = KeyboxRevocationState.ERROR,
                statusMessage = translateText("Berkas keybox.xml tidak ditemukan atau tidak valid"),
                checkedAt = timeFmt.format(now),
            )
        }

        val certFactory = CertificateFactory.getInstance("X.509")
        val keyBlocks = extractKeyBlocks(xmlContent, certFactory)
        val ecCount = keyBlocks.count { it.algorithm == "ecdsa" || it.algorithm == "ec" }
            .let { if (it > 0) it else Regex("""algorithm\s*=\s*"(ecdsa|ec)"""", RegexOption.IGNORE_CASE).findAll(xmlContent).count() }
        val rsaCount = keyBlocks.count { it.algorithm == "rsa" }
            .let { if (it > 0) it else Regex("""algorithm\s*=\s*"rsa"""", RegexOption.IGNORE_CASE).findAll(xmlContent).count() }

        val allCerts = keyBlocks.flatMap { it.certificates }
        val certCount = allCerts.size
        val serials = mutableListOf<String>()
        var earliestDate: Date? = null
        var anyExpired = false
        var anyNotYetValid = false
        var chainValid = true
        var isAospSoftware = false
        val rootTypes = mutableSetOf<String>()
        val warnings = mutableListOf<String>()

        for (block in keyBlocks) {
            if (!block.hasPrivateKey) {
                chainValid = false
                warnings.add(translateFormat("Kunci privat %s tidak ditemukan", block.algorithm.uppercase(Locale.US)))
            }
            val chain = block.certificates
            if (chain.isEmpty()) continue

            val (rType, isAosp) = classifyRootCertificate(chain)
            if (rType.isNotEmpty()) rootTypes.add(rType)
            if (isAosp) isAospSoftware = true

            for (i in chain.indices) {
                val cert = chain[i]
                val hexSerial = cert.serialNumber.toString(16).lowercase(Locale.US)
                if (hexSerial !in serials) serials.add(hexSerial)

                val notAfter = cert.notAfter
                if (notAfter != null) {
                    if (earliestDate == null || notAfter.before(earliestDate)) {
                        earliestDate = notAfter
                    }
                    if (notAfter.before(now)) {
                        anyExpired = true
                    }
                }
                val notBefore = cert.notBefore
                if (notBefore != null && notBefore.after(now)) {
                    anyNotYetValid = true
                }

                // Verify DN continuity and cryptographic signature along the chain
                if (i < chain.lastIndex) {
                    val issuer = chain[i + 1]
                    if (cert.issuerX500Principal != issuer.subjectX500Principal) {
                        chainValid = false
                    } else {
                        try {
                            cert.verify(issuer.publicKey)
                        } catch (_: Exception) {
                            chainValid = false
                        }
                    }
                } else if (cert.subjectX500Principal == cert.issuerX500Principal) {
                    try {
                        cert.verify(cert.publicKey)
                    } catch (_: Exception) {
                        chainValid = false
                    }
                }
            }
        }

        if (ecCount == 0) {
            warnings.add(translateText("Tidak ada kunci ECDSA di keybox"))
        }
        if (rsaCount == 0) {
            warnings.add(translateText("Hanya ECDSA (tanpa pasangan kunci RSA)"))
        }
        val resolvedRootType = rootTypes.joinToString(" / ")
        if (rootTypes.contains("Custom / Unverified")) {
            warnings.add(translateText("Root CA bukan Google Attestation resmi"))
        }

        val earliestStr = earliestDate?.let { dateFmt.format(it) }.orEmpty()
        if (certCount == 0) {
            return KeyboxInspection(
                keyboxName = displayName,
                ecKeyCount = ecCount,
                rsaKeyCount = rsaCount,
                certCount = 0,
                chainValid = false,
                revocationState = KeyboxRevocationState.ERROR,
                statusMessage = translateText("Tidak ada sertifikat X.509 yang terbaca di keybox"),
                checkedAt = timeFmt.format(now),
            )
        }

        if (!checkedOnline) {
            val localState = when {
                anyExpired -> KeyboxRevocationState.EXPIRED
                isAospSoftware || !chainValid || anyNotYetValid -> KeyboxRevocationState.INVALID
                else -> KeyboxRevocationState.UNKNOWN
            }
            val localMsg = when {
                anyExpired -> translateFormat("Sertifikat keybox sudah kedaluwarsa (%s)", earliestStr)
                isAospSoftware -> translateText("Keybox AOSP Software (tidak dapat mencapai STRONG)")
                !chainValid -> translateText("Rantai tanda tangan sertifikat tidak valid")
                anyNotYetValid -> translateText("Sertifikat belum memasuki masa berlaku")
                else -> translateText("Sertifikat terbaca · ketuk Cek Revokasi untuk verifikasi Google")
            }
            return KeyboxInspection(
                keyboxName = displayName,
                ecKeyCount = ecCount,
                rsaKeyCount = rsaCount,
                certCount = certCount,
                serialHexes = serials,
                earliestExpiry = earliestStr,
                isExpired = anyExpired,
                chainValid = chainValid,
                rootType = resolvedRootType,
                warnings = warnings,
                revocationState = localState,
                statusMessage = localMsg,
                checkedAt = timeFmt.format(now),
            )
        }

        if (revocationEntries == null) {
            return KeyboxInspection(
                keyboxName = displayName,
                ecKeyCount = ecCount,
                rsaKeyCount = rsaCount,
                certCount = certCount,
                serialHexes = serials,
                earliestExpiry = earliestStr,
                isExpired = anyExpired,
                chainValid = chainValid,
                rootType = resolvedRootType,
                warnings = warnings,
                revocationState = KeyboxRevocationState.ERROR,
                statusMessage = translateText("Gagal menghubungi server revokasi Google"),
                checkedAt = timeFmt.format(now),
            )
        }

        val revokedDetails = mutableListOf<String>()
        // 1. Check Google Attestation Status JSON (hex + zero-padded hex + decimal)
        for (cert in allCerts) {
            val hit = lookupGoogleStatusRevocation(cert, revocationEntries)
            if (hit != null && hit !in revokedDetails) {
                revokedDetails.add(hit)
            }
        }

        // 2. Check X.509 CRL Distribution Points embedded in certificates (e.g. key_ca1.crl / PrivateCA CRL)
        val crlUrls = allCerts.flatMap { extractCrlUrls(it) }.distinct()
        var crlCheckedCount = 0
        if (crlUrls.isNotEmpty()) {
            val fetchedCrls = mutableListOf<X509CRL>()
            for (crlUrl in crlUrls) {
                fetchX509Crl(crlUrl, certFactory)?.let { crl ->
                    fetchedCrls.add(crl)
                    crlCheckedCount++
                }
            }
            if (crlCheckedCount == 0) {
                warnings.add(translateText("CRL sertifikat tidak dapat dijangkau"))
            }
            for (cert in allCerts) {
                val isRevokedByCrl = fetchedCrls.any { crl ->
                    crl.isRevoked(cert) || crl.getRevokedCertificate(cert.serialNumber) != null
                }
                if (isRevokedByCrl) {
                    val hexSerial = cert.serialNumber.toString(16).lowercase(Locale.US)
                    val tag = "$hexSerial (CRL)"
                    if (revokedDetails.none { it.startsWith(hexSerial) }) {
                        revokedDetails.add(tag)
                    }
                }
            }
        }

        val state = when {
            revokedDetails.isNotEmpty() -> KeyboxRevocationState.REVOKED
            anyExpired -> KeyboxRevocationState.EXPIRED
            isAospSoftware || !chainValid || anyNotYetValid -> KeyboxRevocationState.INVALID
            else -> KeyboxRevocationState.VALID
        }
        val msg = when (state) {
            KeyboxRevocationState.REVOKED ->
                translateFormat("Terdeteksi REVOKED oleh Google (%d serial dicabut)", revokedDetails.size)
            KeyboxRevocationState.EXPIRED ->
                translateFormat("Sertifikat tidak dicabut namun sudah kedaluwarsa (%s)", earliestStr)
            KeyboxRevocationState.INVALID -> when {
                isAospSoftware -> translateText("Keybox AOSP Software (tidak dapat mencapai STRONG)")
                !chainValid -> translateText("Rantai tanda tangan sertifikat tidak valid")
                anyNotYetValid -> translateText("Sertifikat belum memasuki masa berlaku")
                else -> translateText("Sertifikat keybox tidak valid")
            }
            KeyboxRevocationState.VALID -> {
                val rootSuffix = if (resolvedRootType.isNotBlank()) " · $resolvedRootType" else ""
                val crlSuffix = if (crlCheckedCount > 0) " · CRL OK" else ""
                translateText("Valid · rantai & revokasi Google lulus") + rootSuffix + crlSuffix
            }
            else -> ""
        }

        return KeyboxInspection(
            keyboxName = displayName,
            ecKeyCount = ecCount,
            rsaKeyCount = rsaCount,
            certCount = certCount,
            serialHexes = serials,
            revokedSerials = revokedDetails,
            earliestExpiry = earliestStr,
            isExpired = anyExpired,
            chainValid = chainValid,
            rootType = resolvedRootType,
            crlCheckedCount = crlCheckedCount,
            warnings = warnings,
            revocationState = state,
            statusMessage = msg,
            checkedAt = timeFmt.format(now),
        )
    }

    fun inspectActiveKeybox(checkOnline: Boolean = true): KeyboxInspection {
        val readRes = runRoot(
            """
            CUSTOM=${'$'}(sh "$MOD_DIR/aegis_store.sh" get custom_keybox 2>/dev/null)
            if [ "${'$'}CUSTOM" = "1" ]; then
              NAME=${'$'}(sed -n 's/^keybox_name=//p' "$AEGIS_DIR/state" 2>/dev/null | head -1)
            else
              URL=${'$'}(sh "$MOD_DIR/aegis_store.sh" get keybox_url 2>/dev/null)
              NAME=${'$'}{URL##*/}
              NAME=${'$'}{NAME%%\?*}
              if [ -z "${'$'}NAME" ] || [ "${'$'}NAME" = "raw" ]; then
                NAME="Gist Auto (keybox.xml)"
              fi
            fi
            echo "===NAME==="
            echo "${'$'}{NAME:-keybox.xml}"
            echo "===XML==="
            cat "$CFG_DIR/keybox.xml" 2>/dev/null
            """.trimIndent(),
            timeoutSec = 15L,
        )
        val sections = parseSections(readRes.stdout)
        val name = sections["NAME"]?.trim()?.ifBlank { "keybox.xml" } ?: "keybox.xml"
        val xml = sections["XML"].orEmpty()
        val entries = if (checkOnline && xml.contains("Keybox")) fetchRevocationEntries() else null
        return parseKeyboxXmlContent(xml, name, entries, checkOnline)
    }

    fun listVaultKeyboxes(): List<KeyboxVaultItem> {
        val res = runRoot(
            """
            mkdir -p "$VAULT_DIR" 2>/dev/null
            SHA="sha256sum"
            if ! command -v sha256sum >/dev/null 2>&1; then
              for b in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox; do
                [ -x "${'$'}b" ] && SHA="${'$'}b sha256sum" && break
              done
            fi
            ACTIVE_HASH=""
            [ -s "$CFG_DIR/keybox.xml" ] && ACTIVE_HASH=${'$'}(${'$'}SHA < "$CFG_DIR/keybox.xml" 2>/dev/null | awk '{print $1}')
            echo "ACTIVE=${'$'}ACTIVE_HASH"
            for f in "$VAULT_DIR"/*.xml; do
              [ -f "${'$'}f" ] || continue
              fn=${'$'}{f##*/}
              sz=${'$'}(wc -c < "${'$'}f" 2>/dev/null | tr -d ' ')
              h=${'$'}(${'$'}SHA < "${'$'}f" 2>/dev/null | awk '{print $1}')
              printf '%s\t%s\t%s\n' "${'$'}fn" "${'$'}{sz:-0}" "${'$'}h"
            done
            """.trimIndent(),
            timeoutSec = 20L,
        )
        if (!res.isSuccess) return emptyList()
        var activeHash = ""
        val items = mutableListOf<KeyboxVaultItem>()
        for (line in res.stdout.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("ACTIVE=")) {
                activeHash = trimmed.removePrefix("ACTIVE=").trim()
                continue
            }
            val parts = trimmed.split('\t')
            if (parts.size >= 3) {
                val fn = parts[0].trim()
                val sz = parts[1].trim().toLongOrNull() ?: 0L
                val h = parts[2].trim()
                if (fn.isNotEmpty()) {
                    items.add(
                        KeyboxVaultItem(
                            fileName = fn,
                            sizeBytes = sz,
                            isActive = activeHash.isNotEmpty() && activeHash == h,
                            sha256Short = h.take(10),
                        )
                    )
                }
            }
        }
        return items.sortedWith(compareByDescending<KeyboxVaultItem> { it.isActive }.thenBy { it.fileName.lowercase() })
    }

    fun saveCurrentKeyboxToVault(profileName: String): ShellResult {
        val clean = profileName.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
            .ifBlank { "keybox_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}" }
        val finalName = if (clean.endsWith(".xml", ignoreCase = true)) clean else "$clean.xml"
        val qDst = shQuote("$VAULT_DIR/$finalName")
        return runRoot(
            """
            if [ ! -s "$CFG_DIR/keybox.xml" ]; then
              echo "Active keybox.xml not found" >&2
              exit 1
            fi
            mkdir -p "$VAULT_DIR"
            cp -f "$CFG_DIR/keybox.xml" $qDst && chmod 600 $qDst && echo ${shQuote(finalName)}
            """.trimIndent(),
            timeoutSec = 15L,
        )
    }

    fun importKeyboxToVaultFromUri(context: Context, uri: Uri, displayName: String): ShellResult {
        val rawText = try {
            context.contentResolver.openInputStream(uri)?.bufferedReader(StandardCharsets.UTF_8)?.use {
                it.readText()
            } ?: return ShellResult(1, "", translateText("Gagal membaca berkas XML"))
        } catch (e: Exception) {
            return ShellResult(1, "", e.message ?: translateText("Gagal membuka berkas"))
        }
        if (!rawText.contains("<Keybox") || (!rawText.contains("</Keybox>") && !rawText.contains("<AndroidAttestation"))) {
            return ShellResult(1, "", translateText("Format keybox.xml tidak valid"))
        }
        val clean = File(displayName).name
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
            .ifBlank { "vault_${System.currentTimeMillis()}.xml" }
        val finalName = if (clean.endsWith(".xml", ignoreCase = true)) clean else "$clean.xml"
        val tempFile = File(context.cacheDir, "vault_kb_${UUID.randomUUID()}.xml")
        return try {
            tempFile.writeText(rawText, StandardCharsets.UTF_8)
            val qSrc = shQuote(tempFile.absolutePath)
            val qDst = shQuote("$VAULT_DIR/$finalName")
            runRoot(
                """
                mkdir -p "$VAULT_DIR"
                cp -f $qSrc $qDst && chmod 600 $qDst && echo ${shQuote(finalName)}
                """.trimIndent(),
                timeoutSec = 15L,
            )
        } finally {
            tempFile.delete()
        }
    }

    fun activateVaultKeybox(fileName: String): ShellResult {
        val safeName = File(fileName).name
        val qSrc = shQuote("$VAULT_DIR/$safeName")
        val qName = shQuote(safeName)
        return runRoot(
            """
            if [ ! -s $qSrc ]; then
              echo "Vault profile not found" >&2
              exit 1
            fi
            cp -f $qSrc "$CFG_DIR/keybox.xml" && chmod 600 "$CFG_DIR/keybox.xml"
            sh "$MOD_DIR/aegis_store.sh" set custom_keybox 1
            sh "$MOD_DIR/aegis_store.sh" set auto_keybox 0
            sh "$MOD_DIR/aegis_store.sh" state-set keybox_name $qName
            sh "$MOD_DIR/aegis_store.sh" state-del kb_name
            if [ -f "$MOD_DIR/attest.sh" ]; then
              ( MODPATH="$MOD_DIR"; . "$MOD_DIR/attest.sh" 2>/dev/null
                command -v attest_notify >/dev/null 2>&1 && attest_notify ) >/dev/null 2>&1
            fi
            ( . "$MOD_DIR/aegis_store.sh" 2>/dev/null && ag_killpi ) >/dev/null 2>&1
            echo $qName
            """.trimIndent(),
            timeoutSec = 30L,
        )
    }

    fun deleteVaultKeybox(fileName: String): ShellResult {
        val safeName = File(fileName).name
        return runRoot("rm -f ${shQuote("$VAULT_DIR/$safeName")}", timeoutSec = 15L)
    }

    fun fallbackToNextValidVaultKeybox(): ShellResult {
        val items = listVaultKeyboxes().filter { !it.isActive }
        if (items.isEmpty()) {
            return ShellResult(1, "", translateText("Tidak ada profil cadangan lain di Keybox Vault"))
        }
        val entries = fetchRevocationEntries()
        for (item in items) {
            val readRes = runRoot("cat ${shQuote("$VAULT_DIR/${item.fileName}")} 2>/dev/null", timeoutSec = 10L)
            if (!readRes.isSuccess || readRes.stdout.isBlank()) continue
            val inspection = parseKeyboxXmlContent(
                xmlContent = readRes.stdout,
                displayName = item.fileName,
                revocationEntries = entries,
                checkedOnline = entries != null,
            )
            val usable = if (entries != null) {
                inspection.revocationState == KeyboxRevocationState.VALID
            } else {
                !inspection.isExpired &&
                    inspection.certCount > 0 &&
                    inspection.chainValid &&
                    inspection.revocationState != KeyboxRevocationState.INVALID
            }
            if (usable) {
                return activateVaultKeybox(item.fileName)
            }
        }
        return ShellResult(1, "", translateText("Semua profil di Vault terdeteksi revoked atau kedaluwarsa"))
    }

    // --- Stage 2: Environment & Leak Auditor ---
    fun runEnvironmentAudit(): EnvironmentAuditReport {
        val probe = runRoot(
            """
            SE=${'$'}(getenforce 2>/dev/null)
            if [ -z "${'$'}SE" ]; then
              case "${'$'}(cat /sys/fs/selinux/enforce 2>/dev/null)" in
                1) SE=Enforcing ;;
                0) SE=Permissive ;;
                *) SE=Unknown ;;
              esac
            fi
            echo "selinux=${'$'}SE"
            PT=${'$'}(cat /proc/sys/kernel/yama/ptrace_scope 2>/dev/null)
            echo "ptrace=${'$'}{PT:-absent}"
            KP=${'$'}(pidof keystore2 2>/dev/null)
            echo "keystore_pid=${'$'}{KP:-none}"
            INJ=""
            if [ -n "${'$'}KP" ]; then
              INJ=${'$'}(grep -oE '[^ ]*(TEESimulator|TrickyStoreOSS|teesim|tricky_store|inject)[^ ]*' "/proc/${'$'}KP/maps" 2>/dev/null | sort -u | head -1)
            fi
            echo "keystore_inj=${'$'}{INJ:-none}"
            REC=""
            for d in /sdcard/TWRP /sdcard/Fox /sdcard/OrangeFox /sdcard/PBRP /sdcard/SHRP; do
              [ -d "${'$'}d" ] && REC="${'$'}{REC:+${'$'}REC, }${'$'}{d##*/}"
            done
            echo "recovery_dirs=${'$'}{REC:-none}"
            ADB=${'$'}(settings get global adb_enabled 2>/dev/null | tr -d '\r')
            DEV=${'$'}(settings get global development_settings_enabled 2>/dev/null | tr -d '\r')
            echo "adb_enabled=${'$'}{ADB:-0}"
            echo "dev_enabled=${'$'}{DEV:-0}"
            CONF=""
            for c in playintegrityfix playintegrityfork play_integrity_fix tricky_store_v2 TrickyStore TEESimulator TEESimulator-RS safetynet-fix Universal_SafetyNet_Fix MagiskHidePropsConf Yurikey TA_utl TA_enhanced; do
              d="/data/adb/modules/${'$'}c"
              if [ -d "${'$'}d" ] && [ ! -f "${'$'}d/disable" ] && [ ! -f "${'$'}d/remove" ]; then
                CONF="${'$'}{CONF:+${'$'}CONF, }${'$'}c"
              fi
            done
            echo "conflicts=${'$'}{CONF:-none}"
            """.trimIndent(),
            timeoutSec = 20L,
        )

        val kv = parseKv(probe.stdout)
        val checks = mutableListOf<AuditCheckItem>()

        // 1. SELinux
        val se = kv["selinux"].orEmpty().ifBlank { "Unknown" }
        checks.add(
            AuditCheckItem(
                id = "selinux",
                title = "SELinux Mode",
                detail = if (se.equals("Enforcing", ignoreCase = true)) {
                    translateText("Enforcing · aman untuk Play Integrity")
                } else {
                    translateFormat("%s · Play Integrity akan gagal saat Permissive", se)
                },
                severity = if (se.equals("Enforcing", ignoreCase = true)) AuditSeverity.OK else AuditSeverity.CRITICAL,
            )
        )

        // 2. ptrace_scope
        val pt = kv["ptrace"].orEmpty().ifBlank { "absent" }
        val ptBad = pt == "2" || pt == "3"
        checks.add(
            AuditCheckItem(
                id = "ptrace",
                title = "Kernel ptrace_scope",
                detail = if (!ptBad) {
                    translateFormat("Nilai: %s · injeksi keystore2 diizinkan", pt)
                } else {
                    translateFormat("Nilai: %s · memblokir injeksi TEESimulator ke keystore2", pt)
                },
                severity = if (!ptBad) AuditSeverity.OK else AuditSeverity.CRITICAL,
            )
        )

        // 3. Keystore2 injection
        val kp = kv["keystore_pid"].orEmpty()
        val inj = kv["keystore_inj"].orEmpty()
        val injOk = kp.isNotBlank() && kp != "none" && inj.isNotBlank() && inj != "none"
        checks.add(
            AuditCheckItem(
                id = "keystore2",
                title = translateText("Injeksi keystore2"),
                detail = if (injOk) {
                    translateFormat("Aktif pada PID %1\$s (%2\$s)", kp, inj.substringAfterLast('/'))
                } else if (kp == "none" || kp.isBlank()) {
                    translateText("Proses keystore2 tidak ditemukan")
                } else {
                    translateFormat("Library Aegis/TEE belum terpetakan di PID %s", kp)
                },
                severity = if (injOk) AuditSeverity.OK else AuditSeverity.CRITICAL,
            )
        )

        // 4. Recovery folder traces
        val rec = kv["recovery_dirs"].orEmpty()
        val recClean = rec.isBlank() || rec == "none"
        checks.add(
            AuditCheckItem(
                id = "recovery",
                title = translateText("Jejak Folder Recovery"),
                detail = if (recClean) {
                    translateText("Tidak ada folder TWRP/OrangeFox di /sdcard")
                } else {
                    translateFormat("Ditemukan di /sdcard: %s (sering dideteksi app bank)", rec)
                },
                severity = if (recClean) AuditSeverity.OK else AuditSeverity.WARN,
            )
        )

        // 5. USB Debugging & Developer Options
        val adbOn = kv["adb_enabled"] == "1"
        val devOn = kv["dev_enabled"] == "1"
        checks.add(
            AuditCheckItem(
                id = "adb_dev",
                title = "USB Debugging & Dev Options",
                detail = when {
                    adbOn && devOn -> translateText("ADB & Opsi Pengembang aktif · sebagian app bank sensitif")
                    adbOn -> translateText("USB Debugging aktif")
                    devOn -> translateText("Opsi Pengembang aktif (ADB mati)")
                    else -> translateText("Nonaktif · tidak terdeteksi sebagai mode debug")
                },
                severity = if (!adbOn && !devOn) AuditSeverity.OK else AuditSeverity.WARN,
            )
        )

        // 6. Conflicting modules
        val conf = kv["conflicts"].orEmpty()
        val confClean = conf.isBlank() || conf == "none"
        checks.add(
            AuditCheckItem(
                id = "conflicts",
                title = translateText("Konflik Modul Root"),
                detail = if (confClean) {
                    translateText("Tidak ada modul PIF/TrickyStore lain yang bentrok")
                } else {
                    translateFormat("Modul aktif yang berpotensi bentrok: %s", conf)
                },
                severity = if (confClean) AuditSeverity.OK else AuditSeverity.CRITICAL,
            )
        )

        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        return EnvironmentAuditReport(checks = checks, checkedAt = stamp)
    }

    // --- Stage 3: System-Level Ad & Tracker Guard (Hosts + Private DNS) ---
    private const val HOSTS_FILE = "/data/adb/tricky_store/aegis/hosts"

    fun loadAdGuardStatus(): AdGuardStatus {
        val probe = runRoot(
            """
            EN=${'$'}(sh "$MOD_DIR/aegis_store.sh" get adguard_hosts 2>/dev/null)
            URL=${'$'}(sh "$MOD_DIR/aegis_store.sh" get adguard_url 2>/dev/null)
            UPD=${'$'}(sh "$MOD_DIR/aegis_store.sh" state-get adguard_updated 2>/dev/null)
            MNT=0
            grep -qE ' (/system)?/etc/hosts ' /proc/mounts 2>/dev/null && MNT=1
            CNT=0
            if [ -s "$HOSTS_FILE" ]; then
              CNT=${'$'}(grep -cE '^(0\.0\.0\.0|127\.0\.0\.1)[[:space:]]+[^[:space:]#]+' "$HOSTS_FILE" 2>/dev/null || echo 0)
            fi
            PDNS_M=${'$'}(settings get global private_dns_mode 2>/dev/null | tr -d '\r')
            PDNS_H=${'$'}(settings get global private_dns_specifier 2>/dev/null | tr -d '\r')
            echo "enabled=${'$'}{EN:-0}"
            echo "mounted=${'$'}MNT"
            echo "count=${'$'}{CNT:-0}"
            echo "url=${'$'}URL"
            echo "updated=${'$'}UPD"
            echo "pdns_mode=${'$'}PDNS_M"
            echo "pdns_host=${'$'}PDNS_H"
            """.trimIndent(),
            timeoutSec = 20L,
        )
        val kv = parseKv(probe.stdout)
        val rawMode = kv["pdns_mode"].orEmpty().trim()
        val normalizedMode = when {
            rawMode.equals("hostname", ignoreCase = true) -> "hostname"
            rawMode.equals("opportunistic", ignoreCase = true) -> "opportunistic"
            rawMode.isBlank() || rawMode.equals("null", ignoreCase = true) -> "opportunistic"
            else -> "off"
        }
        val rawHost = kv["pdns_host"].orEmpty().trim().takeIf { !it.equals("null", ignoreCase = true) }.orEmpty()
        val rawCount = (kv["count"]?.toIntOrNull() ?: 0)
        val effectiveBlocked = (rawCount - 1).coerceAtLeast(0)
        return AdGuardStatus(
            hostsEnabled = kv["enabled"] == "1",
            hostsMounted = kv["mounted"] == "1",
            blockedDomains = effectiveBlocked,
            hostsUrl = kv["url"]?.takeIf { it.isNotBlank() } ?: AdGuardStatus.DEFAULT_HOSTS_URL,
            hostsUpdatedAt = kv["updated"].orEmpty(),
            privateDnsMode = normalizedMode,
            privateDnsHost = rawHost,
        )
    }

    fun updateAndEnableHosts(rawUrl: String): ShellResult {
        val url = rawUrl.trim().ifBlank { AdGuardStatus.DEFAULT_HOSTS_URL }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return ShellResult(1, "", translateText("URL daftar hosts harus diawali https://"))
        }
        val qUrl = shQuote(url)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val qStamp = shQuote(stamp)
        return runRoot(
            """
            mkdir -p "$AEGIS_DIR/tmp" 2>/dev/null
            TMP="$AEGIS_DIR/tmp/hosts.dl"
            CLEAN="$AEGIS_DIR/tmp/hosts.clean"
            rm -f "${'$'}TMP" "${'$'}CLEAN"
            ABI=""
            case "${'$'}(uname -m)" in
              aarch64) ABI=arm64-v8a ;;
              armv7*|armv8l) ABI=armeabi-v7a ;;
            esac
            BB=""
            for b in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox; do
              [ -x "${'$'}b" ] && BB="${'$'}b" && break
            done
            DL_OK=0
            if [ -n "${'$'}ABI" ] && [ -x "$MOD_DIR/bin/${'$'}ABI/agfetch" ]; then
              "$MOD_DIR/bin/${'$'}ABI/agfetch" -T 25 -o "${'$'}TMP" $qUrl 2>/dev/null && [ -s "${'$'}TMP" ] && DL_OK=1
            fi
            if [ "${'$'}DL_OK" = 0 ] && command -v curl >/dev/null 2>&1; then
              curl -fsSL --connect-timeout 15 --max-time 60 -o "${'$'}TMP" $qUrl 2>/dev/null && [ -s "${'$'}TMP" ] && DL_OK=1
            fi
            if [ "${'$'}DL_OK" = 0 ] && [ -n "${'$'}BB" ]; then
              "${'$'}BB" wget -q -T 25 -O "${'$'}TMP" $qUrl 2>/dev/null && [ -s "${'$'}TMP" ] && DL_OK=1
            fi
            if [ "${'$'}DL_OK" = 0 ]; then
              echo "Failed to download hosts file" >&2
              exit 1
            fi
            {
              echo "127.0.0.1 localhost"
              echo "::1 ip6-localhost"
              tr -d '\r' < "${'$'}TMP" | grep -E '^(0\.0\.0\.0|127\.0\.0\.1)[[:space:]]+[^[:space:]#]+' | grep -vE '[[:space:]](localhost|ip6-localhost|local)$'
            } > "${'$'}CLEAN"
            CNT=${'$'}(wc -l < "${'$'}CLEAN" 2>/dev/null | tr -d ' ')
            if [ "${'$'}{CNT:-0}" -lt 5 ]; then
              rm -f "${'$'}TMP" "${'$'}CLEAN"
              echo "Downloaded file is not a valid hosts blocklist" >&2
              exit 1
            fi
            mv -f "${'$'}CLEAN" "$HOSTS_FILE"
            rm -f "${'$'}TMP"
            chmod 644 "$HOSTS_FILE"
            umount -l /system/etc/hosts 2>/dev/null || true
            if mount -o bind "$HOSTS_FILE" /system/etc/hosts 2>/dev/null; then
              mount -o bind,remount,ro /system/etc/hosts 2>/dev/null || true
              sh "$MOD_DIR/aegis_store.sh" set adguard_hosts 1
              sh "$MOD_DIR/aegis_store.sh" set adguard_url $qUrl
              sh "$MOD_DIR/aegis_store.sh" state-set adguard_updated $qStamp
              echo "${'$'}((CNT - 2))"
              exit 0
            else
              echo "Failed to bind-mount /system/etc/hosts" >&2
              exit 1
            fi
            """.trimIndent(),
            timeoutSec = 90L,
        )
    }

    fun setAdGuardHostsEnabled(enable: Boolean, url: String): ShellResult {
        if (!enable) {
            return runRoot(
                """
                umount -l /system/etc/hosts 2>/dev/null || true
                sh "$MOD_DIR/aegis_store.sh" set adguard_hosts 0
                echo "OFF"
                """.trimIndent(),
                timeoutSec = 20L,
            )
        }
        val check = runRoot("[ -s \"$HOSTS_FILE\" ] && echo 1 || echo 0", timeoutSec = 10L)
        if (check.stdout.trim() == "1") {
            return runRoot(
                """
                chmod 644 "$HOSTS_FILE" 2>/dev/null
                umount -l /system/etc/hosts 2>/dev/null || true
                if mount -o bind "$HOSTS_FILE" /system/etc/hosts 2>/dev/null; then
                  mount -o bind,remount,ro /system/etc/hosts 2>/dev/null || true
                  sh "$MOD_DIR/aegis_store.sh" set adguard_hosts 1
                  echo "ON"
                  exit 0
                else
                  echo "Failed to mount /system/etc/hosts" >&2
                  exit 1
                fi
                """.trimIndent(),
                timeoutSec = 20L,
            )
        }
        return updateAndEnableHosts(url)
    }

    fun setPrivateDns(mode: String, hostname: String = ""): ShellResult {
        val cleanHost = hostname.trim()
        return when (mode) {
            "off" -> runRoot("settings put global private_dns_mode off", timeoutSec = 15L)
            "opportunistic" -> runRoot("settings put global private_dns_mode opportunistic", timeoutSec = 15L)
            "hostname" -> {
                if (cleanHost.isEmpty() || !cleanHost.contains('.')) {
                    return ShellResult(1, "", translateText("Hostname Private DNS tidak valid"))
                }
                val qHost = shQuote(cleanHost)
                runRoot(
                    """
                    settings put global private_dns_specifier $qHost
                    settings put global private_dns_mode hostname
                    """.trimIndent(),
                    timeoutSec = 15L,
                )
            }
            else -> ShellResult(1, "", translateText("Mode Private DNS tidak dikenal"))
        }
    }

    // --- In-App Auto-Update (GitHub Releases + update.json Fallback + Root Auto-Flash) ---
    const val GITHUB_REPO = "noxbits-studio/Aegis"
    private const val GITHUB_LATEST_RELEASE_URL =
        "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
    private const val GITHUB_RELEASES_LIST_URL =
        "https://api.github.com/repos/$GITHUB_REPO/releases?per_page=5"

    private fun buildUpdateJsonUrl(): String =
        listOf("https:", "", "raw.githubusercontent.com", GITHUB_REPO, "main", "update.json").joinToString("/")

    private fun buildReleaseTagUrl(tag: String): String =
        listOf("https:", "", "github.com", GITHUB_REPO, "releases", "tag", tag).joinToString("/")

    private fun buildLatestReleaseHtmlUrl(): String =
        listOf("https:", "", "github.com", GITHUB_REPO, "releases", "latest").joinToString("/")

    fun resolveCurrentVersionForBackground(context: Context): String {
        val prefs = context.getSharedPreferences("aegis_prefs", Context.MODE_PRIVATE)
        val cachedModVer = prefs.getString("last_module_version", "").orEmpty().trim()
        if (cachedModVer.isNotEmpty()) return cachedModVer
        val appVer = try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty().trim()
        } catch (_: Exception) {
            ""
        }
        if (appVer.isNotEmpty()) {
            return if (appVer.startsWith("v", ignoreCase = true)) appVer else "v$appVer"
        }
        return "v1.0.3-alpha"
    }

    fun isRemoteVersionNewer(remoteTag: String, currentVersion: String): Boolean {
        val rClean = remoteTag.trim().removePrefix("v").removePrefix("V")
        val cClean = currentVersion.trim().removePrefix("v").removePrefix("V")
        if (rClean.isEmpty() || rClean.equals(cClean, ignoreCase = true)) return false

        val rParts = rClean.split("-", limit = 2)
        val cParts = cClean.split("-", limit = 2)

        val rNums = rParts[0].split(".").map { it.toIntOrNull() ?: 0 }
        val cNums = cParts[0].split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rNums.size, cNums.size)
        for (i in 0 until maxLen) {
            val rv = rNums.getOrElse(i) { 0 }
            val cv = cNums.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }

        val rPre = rParts.getOrNull(1)?.lowercase(Locale.US).orEmpty()
        val cPre = cParts.getOrNull(1)?.lowercase(Locale.US).orEmpty()
        if (rPre == cPre) return false
        if (rPre.isEmpty() && cPre.isNotEmpty()) return true  // stable > pre-release
        if (rPre.isNotEmpty() && cPre.isEmpty()) return false // pre-release < stable

        fun preRank(pre: String): Int = when {
            pre.startsWith("alpha") -> 1
            pre.startsWith("beta") -> 2
            pre.startsWith("rc") -> 3
            else -> 0
        }
        val rRank = preRank(rPre)
        val cRank = preRank(cPre)
        if (rRank != cRank) return rRank > cRank
        return rPre > cPre
    }

    private fun fetchJsonText(
        url: String,
        acceptHeader: String = "application/vnd.github+json",
        allowRootFallback: Boolean = true,
    ): Pair<Int, String?> {
        // 1. Direct HTTPS via Android stack
        try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                useCaches = false
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Accept", acceptHeader)
                setRequestProperty("User-Agent", "Aegis-Android")
                setRequestProperty("Cache-Control", "no-cache")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                conn.disconnect()
                return code to body
            }
            conn.disconnect()
            if (code == 404) return 404 to null
        } catch (_: Exception) {
            // Fall through to optional root fallback
        }

        if (!allowRootFallback) return -1 to null

        // 2. Fallback via root agfetch / curl
        val qUrl = shQuote(url)
        val qAccept = shQuote("Accept: $acceptHeader")
        val res = runRoot(
            """
            ABI=""
            case "${'$'}(uname -m)" in
              aarch64) ABI=arm64-v8a ;;
              armv7*|armv8l) ABI=armeabi-v7a ;;
            esac
            if [ -n "${'$'}ABI" ] && [ -x "$MOD_DIR/bin/${'$'}ABI/agfetch" ]; then
              "$MOD_DIR/bin/${'$'}ABI/agfetch" -T 15 $qUrl 2>/dev/null
            elif command -v curl >/dev/null 2>&1; then
              curl -fsSL -H $qAccept -H "User-Agent: Aegis-Android" --connect-timeout 10 --max-time 15 $qUrl 2>/dev/null
            fi
            """.trimIndent(),
            timeoutSec = 25L,
        )
        val trimmed = res.stdout.trimStart()
        if (res.isSuccess && (trimmed.startsWith("{") || trimmed.startsWith("["))) {
            return 200 to res.stdout
        }
        return -1 to null
    }

    private fun parseGithubReleaseObject(json: JSONObject, currentVersion: String): AppUpdateInfo {
        val tag = json.optString("tag_name", "").trim()
        val title = json.optString("name", "").trim().ifBlank { "Aegis $tag" }
        val body = json.optString("body", "").trim()
        val htmlUrl = json.optString("html_url", "").trim()
            .ifBlank { buildLatestReleaseHtmlUrl() }

        var zipUrl = ""
        var assetName = ""
        var assetSize = 0L
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val obj = assets.optJSONObject(i) ?: continue
                val name = obj.optString("name", "")
                if (name.endsWith(".zip", ignoreCase = true)) {
                    zipUrl = obj.optString("browser_download_url", "")
                    assetName = name
                    assetSize = obj.optLong("size", 0L)
                    break
                }
            }
        }

        val newer = tag.isNotEmpty() && isRemoteVersionNewer(tag, currentVersion)
        return AppUpdateInfo(
            currentVersion = currentVersion,
            latestTag = tag.ifBlank { currentVersion },
            title = title,
            changelog = body,
            zipUrl = zipUrl,
            assetName = assetName,
            assetSizeBytes = assetSize,
            htmlUrl = htmlUrl,
            isUpdateAvailable = newer,
        )
    }

    private fun fetchFromUpdateJson(currentVersion: String, allowRootFallback: Boolean): AppUpdateInfo? {
        val (_, raw) = fetchJsonText(
            url = appendCacheBuster(buildUpdateJsonUrl()),
            acceptHeader = "application/json",
            allowRootFallback = allowRootFallback,
        )
        if (raw.isNullOrBlank()) return null
        return try {
            val json = JSONObject(raw)
            val tag = json.optString("version", "").trim()
            if (tag.isEmpty()) return null
            val zipUrl = json.optString("zipUrl", "").trim()
            val changelogUrl = json.optString("changelog", "").trim()
            val changelogBody = if (changelogUrl.startsWith("https://")) {
                fetchJsonText(
                    url = appendCacheBuster(changelogUrl),
                    acceptHeader = "text/plain",
                    allowRootFallback = false,
                ).second?.trim().orEmpty()
            } else {
                ""
            }
            val assetName = zipUrl.substringAfterLast('/').substringBefore('?')
            val newer = isRemoteVersionNewer(tag, currentVersion)
            AppUpdateInfo(
                currentVersion = currentVersion,
                latestTag = tag,
                title = "Aegis $tag",
                changelog = changelogBody,
                zipUrl = zipUrl,
                assetName = assetName,
                assetSizeBytes = 0L,
                htmlUrl = buildReleaseTagUrl(tag),
                isUpdateAvailable = newer,
            )
        } catch (_: Exception) {
            null
        }
    }

    fun checkForGithubUpdate(
        currentVersion: String,
        allowRootFallback: Boolean = true,
    ): AppUpdateInfo {
        var bestCandidate: AppUpdateInfo? = null
        var anyNetworkSuccess = false

        // 1. Check /releases/latest (official stable/latest release)
        val (latestCode, latestRaw) = fetchJsonText(
            url = GITHUB_LATEST_RELEASE_URL,
            allowRootFallback = allowRootFallback,
        )
        if (latestCode == 200 && !latestRaw.isNullOrBlank()) {
            anyNetworkSuccess = true
            try {
                bestCandidate = parseGithubReleaseObject(JSONObject(latestRaw), currentVersion)
            } catch (_: Exception) {
                // Ignore parse failure and try releases list
            }
        } else if (latestCode == 404) {
            anyNetworkSuccess = true
        }

        // 2. Also check /releases?per_page=5 so pre-releases (-alpha / -beta) are detected
        if (bestCandidate == null || !bestCandidate.isUpdateAvailable) {
            val (listCode, listRaw) = fetchJsonText(
                url = GITHUB_RELEASES_LIST_URL,
                allowRootFallback = allowRootFallback,
            )
            if (listCode == 200 && !listRaw.isNullOrBlank()) {
                anyNetworkSuccess = true
                try {
                    val arr = JSONArray(listRaw)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        if (obj.optBoolean("draft", false)) continue
                        val parsed = parseGithubReleaseObject(obj, currentVersion)
                        if (bestCandidate == null ||
                            isRemoteVersionNewer(parsed.latestTag, bestCandidate.latestTag)
                        ) {
                            bestCandidate = parsed
                        }
                    }
                } catch (_: Exception) {
                    // Ignore parse failure
                }
            }
        }

        // 3. Fallback to update.json (same endpoint KernelSU uses; avoids GitHub API rate limits)
        if (bestCandidate == null || !bestCandidate.isUpdateAvailable) {
            val fromUpdateJson = fetchFromUpdateJson(currentVersion, allowRootFallback)
            if (fromUpdateJson != null) {
                anyNetworkSuccess = true
                if (bestCandidate == null ||
                    isRemoteVersionNewer(fromUpdateJson.latestTag, bestCandidate.latestTag)
                ) {
                    bestCandidate = fromUpdateJson
                }
            }
        }

        if (bestCandidate != null) return bestCandidate
        if (anyNetworkSuccess) {
            return AppUpdateInfo(
                currentVersion = currentVersion,
                latestTag = currentVersion,
                isUpdateAvailable = false,
            )
        }
        return AppUpdateInfo(
            currentVersion = currentVersion,
            errorMessage = translateText("Gagal memeriksa pembaruan dari GitHub"),
        )
    }

    fun downloadAndFlashUpdate(zipUrl: String): ShellResult {
        val cleanUrl = zipUrl.trim()
        if (!cleanUrl.startsWith("https://")) {
            return ShellResult(1, "", translateText("URL berkas pembaruan tidak valid"))
        }
        val qUrl = shQuote(cleanUrl)
        return runRoot(
            """
            TMP_ZIP="/data/local/tmp/aegis_update.zip"
            rm -f "${'$'}TMP_ZIP"
            ABI=""
            case "${'$'}(uname -m)" in
              aarch64) ABI=arm64-v8a ;;
              armv7*|armv8l) ABI=armeabi-v7a ;;
            esac
            BB=""
            for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox /data/adb/ap/bin/busybox; do
              [ -x "${'$'}b" ] && BB="${'$'}b" && break
            done

            DL_OK=0
            if [ -n "${'$'}ABI" ] && [ -x "$MOD_DIR/bin/${'$'}ABI/agfetch" ]; then
              "$MOD_DIR/bin/${'$'}ABI/agfetch" -T 60 -o "${'$'}TMP_ZIP" $qUrl 2>/dev/null && [ -s "${'$'}TMP_ZIP" ] && DL_OK=1
            fi
            if [ "${'$'}DL_OK" = 0 ] && command -v curl >/dev/null 2>&1; then
              curl -fsSL --connect-timeout 15 --max-time 180 -o "${'$'}TMP_ZIP" $qUrl 2>/dev/null && [ -s "${'$'}TMP_ZIP" ] && DL_OK=1
            fi
            if [ "${'$'}DL_OK" = 0 ] && [ -n "${'$'}BB" ]; then
              "${'$'}BB" wget -q -T 60 -O "${'$'}TMP_ZIP" $qUrl 2>/dev/null && [ -s "${'$'}TMP_ZIP" ] && DL_OK=1
            fi

            if [ "${'$'}DL_OK" = 0 ] || [ ! -s "${'$'}TMP_ZIP" ]; then
              rm -f "${'$'}TMP_ZIP"
              echo "Failed to download update package" >&2
              exit 1
            fi

            MAGIC=${'$'}(head -c 2 "${'$'}TMP_ZIP" 2>/dev/null)
            if [ "${'$'}MAGIC" != "PK" ]; then
              rm -f "${'$'}TMP_ZIP"
              echo "Downloaded file is not a valid ZIP archive" >&2
              exit 1
            fi

            MGR=""
            if [ -x /data/adb/ksud ]; then
              MGR="/data/adb/ksud module install"
            elif command -v ksud >/dev/null 2>&1; then
              MGR="ksud module install"
            elif [ -x /data/adb/apd ]; then
              MGR="/data/adb/apd module install"
            elif command -v apd >/dev/null 2>&1; then
              MGR="apd module install"
            elif command -v magisk >/dev/null 2>&1; then
              MGR="magisk --install-module"
            fi

            if [ -z "${'$'}MGR" ]; then
              rm -f "${'$'}TMP_ZIP"
              echo "No supported root manager CLI found (ksud/apd/magisk)" >&2
              exit 1
            fi

            ${'$'}MGR "${'$'}TMP_ZIP"
            RC=$?
            rm -f "${'$'}TMP_ZIP"
            exit ${'$'}RC
            """.trimIndent(),
            timeoutSec = 240L,
        )
    }

    fun rebootDevice(): ShellResult {
        return runRoot("svc power reboot || reboot", timeoutSec = 15L)
    }

    private fun parseSections(raw: String): Map<String, String> {
        val result = mutableMapOf<String, StringBuilder>()
        var currentKey = ""
        for (line in raw.lines()) {
            if (line.startsWith("===") && line.endsWith("===") && line.length > 6) {
                currentKey = line.removePrefix("===").removeSuffix("===")
                result[currentKey] = StringBuilder()
            } else if (currentKey.isNotEmpty()) {
                result[currentKey]?.appendLine(line)
            }
        }
        return result.mapValues { it.value.toString().trimEnd() }
    }

    private fun parseKv(raw: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (line in raw.lines()) {
            val idx = line.indexOf('=')
            if (idx > 0) {
                map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        return map
    }
}
