#!/system/bin/sh
MODDIR="${0%/*}"
MODPATH="$MODDIR"
cd "$MODDIR"

(set +o standalone) 2>/dev/null && set +o standalone
unset ASH_STANDALONE

[ -f "$MODDIR/common_func.sh" ] && . "$MODDIR/common_func.sh"
# Settings, state and logs: one directory, one key=value file (see aegis_store.sh).
[ -f "$MODDIR/aegis_store.sh" ] && . "$MODDIR/aegis_store.sh"
: "${AG_LOGS:=/data/adb/tricky_store/aegis/logs}"
mkdir -p "$AG_LOGS" 2>/dev/null

# --- Play Integrity engine adapter ---
CONFIG_DIR=/data/adb/tricky_store
if [ -f "$MODDIR/engine.sh" ]; then
    . "$MODDIR/engine.sh"
else
    log -t "Aegis" "engine.sh missing — no fingerprint handling this boot"
    engine_autopif()       { return 1; }
    engine_install_pif()   { return 1; }
    engine_enforce_spoof() { return 0; }
    ENGINE=none
fi

# --- Attestation engine adapter (TEESimulator-RS | TrickyStoreOSS) -----------
if [ -f "$MODDIR/attest.sh" ]; then
    . "$MODDIR/attest.sh"
else
    attest_early() { return 1; }
    attest_start() { "$MODDIR/supervisor" "$MODDIR/daemon" "$MODDIR" & }
    attest_alive() { pidof TEESimulator >/dev/null 2>&1 || pidof daemon >/dev/null 2>&1; }
fi

if attest_early 2>/dev/null; then
    resetprop_if_diff ro.boot.verifiedbootstate green
    resetprop_if_diff vendor.boot.verifiedbootstate green
    resetprop_if_diff ro.boot.vbmeta.device_state locked
    resetprop_if_diff vendor.boot.vbmeta.device_state locked
    resetprop_if_diff ro.boot.flash.locked 1
    resetprop_if_diff ro.secureboot.lockstate locked
    resetprop_if_diff ro.boot.veritymode enforcing
    resetprop_if_diff vendor.boot.veritymode enforcing
    attest_start
fi

# --- Recovery mode guard ---
resetprop_if_match ro.boot.mode recovery unknown
resetprop_if_match ro.bootmode recovery unknown
resetprop_if_match ro.boot.bootmode recovery unknown
resetprop_if_match vendor.boot.mode recovery unknown
resetprop_if_match vendor.boot.bootmode recovery unknown

# --- SELinux enforcement ---
resetprop_if_diff ro.boot.selinux enforcing
if ! ${SKIPDELPROP:-false}; then
    delprop_if_exist ro.build.selinux 2>/dev/null || true
fi
if [ "$(toybox cat /sys/fs/selinux/enforce 2>/dev/null)" = "0" ]; then
    chmod 640 /sys/fs/selinux/enforce
    chmod 440 /sys/fs/selinux/policy
fi

# --- Late properties (after boot_completed) — required for some OEMs ---
{
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 1; done

# Verified-boot / bootloader-lock fingerprint
resetprop_if_diff ro.secureboot.lockstate locked
resetprop_if_diff ro.boot.flash.locked 1
resetprop_if_diff ro.boot.realme.lockstate 1
resetprop_if_diff ro.boot.vbmeta.device_state locked
resetprop_if_diff vendor.boot.verifiedbootstate green
resetprop_if_diff ro.boot.verifiedbootstate green
resetprop_if_diff ro.boot.veritymode enforcing
resetprop_if_diff vendor.boot.veritymode enforcing
resetprop_if_diff vendor.boot.vbmeta.device_state locked
resetprop_if_diff sys.oem_unlock_allowed 0
resetprop_if_diff ro.boot.warranty_bit 0
resetprop_if_diff ro.warranty_bit 0
resetprop_if_diff ro.secure 1
resetprop_if_diff ro.debuggable 0
resetprop_if_diff ro.adb.secure 1
resetprop_if_diff service.adb.root 0
resetprop_if_diff ro.boot.vbmeta.invalidate_on_error yes

# --- LineageOS prop scrub ---
LV=$(getprop ro.product.vendor.name 2>/dev/null)
case "$LV" in
    lineage_*) resetprop -n ro.product.vendor.name "${LV#lineage_}" ;;
esac
for LP in vendor.camera.aux.packagelist persist.vendor.camera.privapp.list; do
    LCV=$(getprop "$LP" 2>/dev/null)
    case "$LCV" in
        *org.lineageos.aperture*)
            LCV=$(echo "$LCV" | sed -e 's/,org\.lineageos\.aperture//g' \
                                    -e 's/org\.lineageos\.aperture,//g' \
                                    -e 's/^org\.lineageos\.aperture$//')
            resetprop -n "$LP" "$LCV"
            ;;
    esac
done
ag_on hide_rom_markers && \
    resetprop --delete init.svc.vendor.lineage_health 2>/dev/null

[ -x "$MODPATH/rom_spoof_block.sh" ] && sh "$MODPATH/rom_spoof_block.sh" settings 2>/dev/null

# --- DenyList: add the Google Play stack (entries only; never enforcement) ---
[ -f "$MODDIR/denylist.sh" ] && sh "$MODDIR/denylist.sh" 2>/dev/null

# --- Systemless Ad & Tracker Guard hosts bind-mount ---
if ag_on adguard_hosts && [ -s "$CONFIG_DIR/aegis/hosts" ]; then
    chmod 644 "$CONFIG_DIR/aegis/hosts" 2>/dev/null
    mount -o bind "$CONFIG_DIR/aegis/hosts" /system/etc/hosts 2>/dev/null
    mount -o bind,remount,ro /system/etc/hosts 2>/dev/null
fi
}&

# --- Conflict re-scan on every boot ---
if [ -x "$MODDIR/conflict_scan.sh" ]; then
    MODPATH="$MODDIR" sh "$MODDIR/conflict_scan.sh" >/dev/null 2>&1
    n=$?
    [ "$n" -gt 0 ] && log -t "Aegis" "disabled $n conflicting module(s) at boot"
fi

# --- Wait for boot, then start TEE simulator ---
while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done

for proc in supervisor daemon; do
  for pid in $(pidof "$proc" 2>/dev/null); do
    kill -9 "$pid" 2>/dev/null
  done
done
if [ "${ATTEST:-}" != teesim ]; then
  for pid in $(pidof TEESimulator 2>/dev/null); do kill -9 "$pid" 2>/dev/null; done
  pkill -9 -f TEESimulator 2>/dev/null || true
fi

if ! attest_alive 2>/dev/null; then
    attest_start
fi

# --- Anti-detection hardening ---
{
    sleep 8
    if ag_on logcat_cleanup && [ -f "$MODDIR/logcat_cleanup.sh" ]; then
        MODPATH="$MODDIR" sh "$MODDIR/logcat_cleanup.sh" >/dev/null 2>&1 &
    fi
} &

# --- VBMeta digest (deferred, bounded) ---
{
sleep 60
_valid_hash() {
    case "$1" in ''|*[!0-9a-fA-F]*) return 1 ;; esac
    [ "${#1}" -eq 64 ] || return 1
    case "$1" in *[!0]*) return 0 ;; *) return 1 ;; esac
}
_cur=$(resetprop ro.boot.vbmeta.digest 2>/dev/null | tr 'A-F' 'a-f' | tr -d ' \t\r\n')
if ! _valid_hash "$_cur"; then
    _bh=""
    if command -v st_get >/dev/null 2>&1; then
        _cached=$(st_get boot_hash | tr 'A-F' 'a-f' | tr -d ' \t\r\n')
        _valid_hash "$_cached" && _bh="$_cached"
    fi
    if [ -z "$_bh" ]; then
        for p in /dev/block/by-name/vbmeta /dev/block/by-name/vbmeta_a /dev/block/bootdevice/by-name/vbmeta; do
            [ -e "$p" ] && VBMETA_BLK="$p" && break
        done
        if [ -n "$VBMETA_BLK" ]; then
            _calc=$(dd if="$VBMETA_BLK" bs=4096 count=16 2>/dev/null | sha256sum 2>/dev/null | cut -d' ' -f1 | tr -d ' \t\r\n')
            _valid_hash "$_calc" && _bh="$_calc"
        fi
    fi
    if _valid_hash "$_bh"; then
        command -v st_set >/dev/null 2>&1 && st_set boot_hash "$_bh"
        resetprop -n ro.boot.vbmeta.digest "$_bh"
        log -t "Aegis" "VBMeta digest set: $(printf '%s' "$_bh" | cut -c1-16)... (resolved)"
        [ "$ATTEST" = teesim ] && command -v teesim_gen_config >/dev/null 2>&1 && teesim_gen_config
    fi
fi
}&

# --- Housekeeping in background ---
{
    sleep 3
    for rdir in TWRP Fox OrangeFox PBRP PitchBlack Recovery; do
        target="/sdcard/$rdir"
        if [ -d "$target" ] && [ "$(ls -A "$target" 2>/dev/null)" ]; then
            mv "$target" "/data/adb/.recovery_backup_${rdir}" 2>/dev/null
        elif [ -d "$target" ]; then
            rmdir "$target" 2>/dev/null
        fi
    done
    rm -f /sdcard/.twrps 2>/dev/null
}&

# --- TEESimulator watchdog ---
{
    while true; do
        sleep 120
        if ! attest_alive; then
            log -t "Aegis" "attestation daemon died, restarting..."
            attest_start
        fi
    done
}&

# --- First-boot auto-action (once per install) ---
if [ ! -f "$MODDIR/.bootstrapped" ]; then
{
    sleep 5
    j=0
    until ping -c1 -W2 1.1.1.1 >/dev/null 2>&1; do
        j=$((j+1)); [ $j -gt 6 ] && break
        sleep 2
    done
    log -t "Aegis-boot" "first boot: auto-pressing Action"

    BB=""
    for bb in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox \
              /data/adb/modules/busybox-ndk/system/*/busybox; do
        [ -x "$bb" ] && BB="$bb" && break
    done
    if [ -n "$BB" ]; then
        AG_FAST=1 "$BB" sh "$MODDIR/action.sh" >"$AG_LOGS/action-boot.log" 2>&1
    else
        AG_FAST=1 sh "$MODDIR/action.sh" >"$AG_LOGS/action-boot.log" 2>&1
    fi

    touch "$MODDIR/.bootstrapped"
    log -t "Aegis-boot" "first boot: Action done"
}&
fi

if grep -q '^ENGINE=none' "$MODDIR/engine.sh" 2>/dev/null; then
    { sleep 90; sh "$MODDIR/lite_pif_sync.sh" 2>&1 | log -t "Aegis-boot"; } &
fi

# --- Periodic refresh (fingerprint + keybox, configurable via Aegis app) ---
{
    export MODPATH="$MODDIR"
    RESET=0
    read LOOP_PID _ < /proc/self/stat 2>/dev/null || LOOP_PID=$$
    st_set refresh "$LOOP_PID $(_proc_start "$LOOP_PID")"
    trap '[ -n "$SLEEP_PID" ] && { RESET=1; kill "$SLEEP_PID" 2>/dev/null; }' CONT
    while true; do
        sleep "$(ag_int interval_sec 60)" &
        SLEEP_PID=$!
        wait "$SLEEP_PID" 2>/dev/null
        SLEEP_PID=""
        if [ "$RESET" = 1 ]; then
            RESET=0
            continue
        fi
        if ! ag_on custom_pif && ag_on auto_fp && [ "${ENGINE:-none}" != "none" ]; then
            engine_autopif >"$AG_LOGS/autopif.log" 2>&1
            cat "$AG_LOGS/autopif.log" 2>/dev/null | log -t "Aegis-hourly"
            [ -f "$MODDIR/sync_patch.sh" ] && sh "$MODDIR/sync_patch.sh" 2>&1 | log -t "Aegis-hourly"
            engine_enforce_spoof
        elif [ "${ENGINE:-none}" = "none" ] && ag_on auto_fp; then
            sh "$MODDIR/lite_pif_sync.sh" 2>&1 | log -t "Aegis-hourly"
        fi
        if ! ag_on custom_keybox && ag_on auto_keybox && [ -x "$MODDIR/keybox_fetch.sh" ]; then
            kbout=$(sh "$MODDIR/keybox_fetch.sh" 2>&1)
            kbrc=$?
            [ -n "$kbout" ] && echo "$kbout" | log -t "Aegis-hourly"
            if [ "$kbrc" = "0" ]; then
                log -t "Aegis-hourly" "keybox updated, restarting PI"
                ag_killpi
            fi
        fi
        command -v teesim_gen_config >/dev/null 2>&1 && teesim_gen_config
    done
}&
