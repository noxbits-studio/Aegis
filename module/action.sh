#!/system/bin/sh
# Aegis action button.
# Shows each step progressively with structured CLI status feedback.

case "$0" in
    */*) MODPATH=$(cd "${0%/*}" 2>/dev/null && pwd) ;;
    *)   MODPATH="$PWD" ;;
esac
[ -z "$MODPATH" ] && MODPATH="$PWD"
cd "$MODPATH" 2>/dev/null

# Hop into the manager's busybox ash before doing anything else.
if [ -z "$AG_ASH" ]; then
    for bb in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox \
              /data/adb/modules/busybox-ndk/system/*/busybox; do
        if [ -x "$bb" ]; then
            export AG_ASH=1
            exec "$bb" sh "$MODPATH/action.sh" "$@"
        fi
    done
fi
(set +o standalone) 2>/dev/null && set +o standalone
unset ASH_STANDALONE

if [ "${AG_FAST:-0}" = "1" ]; then
    sleep() { :; }
else
    sleep() { command sleep 0.2 >/dev/null 2>&1 || :; }
fi

# `action.sh logs` — dump a diagnostic bundle and exit.
if [ "$1" = "logs" ] && [ -x "$MODPATH/collect_logs.sh" ]; then
    p=$(sh "$MODPATH/collect_logs.sh")
    echo "Log written to: $p"
    exit 0
fi

CONFIG_DIR=/data/adb/tricky_store
LINE="----------------------------------"
VER=$(grep -m1 '^version=' "$MODPATH/module.prop" 2>/dev/null | cut -d= -f2-)
VER=${VER%% (*}

row() { printf '%-8s %s\n' "[$1]" "$2"; }
sub() { printf '         %s\n' "$1"; }

# --- Header first: print BEFORE any init that might hang or fail. ---
echo "AEGIS · ${VER:-v1.0.2-alpha}"
echo "$LINE"

# Centralized settings/state/logs (see aegis_store.sh).
[ -f "$MODPATH/aegis_store.sh" ] && . "$MODPATH/aegis_store.sh" && ag_init
: "${AG_LOGS:=/data/adb/tricky_store/aegis/logs}"
mkdir -p "$AG_LOGS" 2>/dev/null

# --- ABI + fetchers ---
case "$(uname -m)" in
    aarch64)        ABI=arm64-v8a ;;
    armv7*|armv8l)  ABI=armeabi-v7a ;;
    x86_64)         ABI=x86_64 ;;
    i?86)           ABI=x86 ;;
    *)              ABI="" ;;
esac
AGFETCH=""
[ -n "$ABI" ] && [ -x "$MODPATH/bin/$ABI/agfetch" ] && AGFETCH="$MODPATH/bin/$ABI/agfetch"
BB=""
for bb in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox \
          /data/adb/modules/busybox-ndk/system/*/busybox; do
    [ -x "$bb" ] && BB="$bb" && break
done
SED_I="sed -i"
[ -n "$BB" ] && SED_I="$BB sed -i"

TO=""
if timeout -k 1 5 true >/dev/null 2>&1; then TO="timeout -k 3"
elif timeout 5 true >/dev/null 2>&1; then TO="timeout"
elif [ -n "$BB" ] && "$BB" timeout -k 1 5 true >/dev/null 2>&1; then TO="$BB timeout -k 3"
elif [ -n "$BB" ] && "$BB" timeout 5 true >/dev/null 2>&1; then TO="$BB timeout"
fi
bounded() { _bs="$1"; shift; if [ -n "$TO" ]; then $TO "$_bs" "$@"; else "$@"; fi; }

# --- Play Integrity engine adapter ---
if [ -f "$MODPATH/engine.sh" ]; then
    . "$MODPATH/engine.sh"
else
    row "FAIL" "engine.sh missing"
    sub "Broken install; reflash the module"
    exit 1
fi

dl_out() {
    if [ -n "$AGFETCH" ]; then bounded 120 $AGFETCH -T 20 "$1" 2>/dev/null && return 0; fi
    if [ -n "$BB" ]; then bounded 120 $BB wget -q -T 20 -O - "$1" 2>/dev/null && return 0; fi
    if command -v curl >/dev/null 2>&1; then bounded 120 curl -fsSL --connect-timeout 15 --speed-limit 1 --speed-time 20 --max-time 110 "$1" 2>/dev/null && return 0; fi
    if command -v wget >/dev/null 2>&1; then bounded 120 wget -q -T 20 -O - "$1" 2>/dev/null && return 0; fi
    return 1
}
dl_to() {
    if [ -n "$AGFETCH" ]; then rm -f "$1"; bounded 600 $AGFETCH -T 60 -o "$1" "$2" 2>/dev/null; [ -s "$1" ] && return 0; fi
    if [ -n "$BB" ]; then rm -f "$1"; bounded 600 $BB wget -q -T 60 -O "$1" "$2" 2>/dev/null; [ -s "$1" ] && return 0; fi
    if command -v curl >/dev/null 2>&1; then rm -f "$1"; bounded 600 curl -fsSL --connect-timeout 15 --speed-limit 1 --speed-time 60 --max-time 590 -o "$1" "$2" 2>/dev/null; [ -s "$1" ] && return 0; fi
    if command -v wget >/dev/null 2>&1; then rm -f "$1"; bounded 600 wget -q -T 60 -O "$1" "$2" 2>/dev/null; [ -s "$1" ] && return 0; fi
    return 1
}

HAS_WARN=0
row "INIT" "Starting sync..."
sleep 1

# --- Step 1: Target list ---
[ -x "$MODPATH/build_target_txt.sh" ] && \
    bounded 180 sh "$MODPATH/build_target_txt.sh" "$CONFIG_DIR/target.txt" >/dev/null 2>&1
TGT_N=$(grep -cvE '^[[:space:]]*$' "$CONFIG_DIR/target.txt" 2>/dev/null)
row "TARGET" "${TGT_N:-0} apps synced to target.txt"
sleep 1

# --- Step 2: Keybox ---
if ag_on custom_keybox; then
    if [ -s "$CONFIG_DIR/keybox.xml" ] && head -c 4096 "$CONFIG_DIR/keybox.xml" | grep -q "Keybox"; then
        row "SKIP" "Custom keybox active (fetch skipped)"
        sub "Disable custom mode in Aegis app for auto-fetch"
    else
        HAS_WARN=1
        row "WARN" "Custom keybox enabled but file not set"
    fi
elif [ -x "$MODPATH/keybox_fetch.sh" ]; then
    net_ok() {
        bounded 4 ping -c1 -W2 1.1.1.1 >/dev/null 2>&1 && return 0
        bounded 4 ping -c1 -W2 8.8.8.8 >/dev/null 2>&1 && return 0
        _kb_u="${KEYBOX_URL:-$(ag_get keybox_url 2>/dev/null)}"
        _h=$(echo "${_kb_u:-gist.githubusercontent.com}" | sed -e 's#^[a-z]*://##' -e 's#/.*##' -e 's#:.*##')
        [ -n "$BB" ] && bounded 5 "$BB" nslookup "$_h" >/dev/null 2>&1 && return 0
        return 1
    }
    if ! net_ok; then
        HAS_WARN=1
        row "WARN" "No internet connection; keybox fetch skipped"
        sub "Reconnect and run Action again"
    else
        bounded 400 sh "$MODPATH/keybox_fetch.sh" >/dev/null 2>&1
        case "$?" in
            0) row "KEYBOX" "Updated successfully" ;;
            2) row "KEYBOX" "Valid (already up to date)" ;;
            *) HAS_WARN=1
               row "WARN" "Keybox fetch failed"
               if [ -s "$CONFIG_DIR/keybox.xml" ] && head -c 4096 "$CONFIG_DIR/keybox.xml" | grep -q "Keybox"; then
                   sub "Server unreachable; kept existing keybox"
               else
                   sub "Server unreachable; no keybox installed"
               fi ;;
        esac
    fi
else
    HAS_WARN=1
    row "WARN" "keybox_fetch.sh not available"
fi
sleep 1

if [ "$ENGINE" = "none" ]; then
    _synced=$(bounded 180 sh "$MODPATH/lite_pif_sync.sh" 2>/dev/null)
    case "$_synced" in
        "OK fork")   row "PIF" "Synced with PlayIntegrityFork"
                     sub "Manage fingerprint in Fork manager" ;;
        "OK inject") row "PIF" "Synced with PlayIntegrityFix (inject)"
                     sub "Manage fingerprint in inject manager" ;;
        *)           row "SKIP" "PIF-less build (attestation + keybox only)" ;;
    esac
    sleep 1
else
    # --- Step 3: Fingerprint ---
    if ag_on custom_pif; then
        _pn=$(st_get pif_name 2>/dev/null)
        _pm=$(st_get pif_model 2>/dev/null)
        row "SKIP" "Custom fingerprint active (fetch skipped)"
        [ -n "$_pm" ] && sub "Model : $_pm"
        [ -n "$_pn" ] && sub "File  : $_pn"
    else
        FP_OK=0
        MODPATH="$MODPATH" CONFIG_DIR="$CONFIG_DIR" SED_I="$SED_I" \
            bounded "$ENGINE_AUTOPIF_TIMEOUT" \
            sh -c '. "$MODPATH/engine.sh"; engine_autopif' \
            >"$AG_LOGS/autopif.log" 2>&1 && FP_OK=1

        if [ "$FP_OK" = 1 ]; then
            row "PIF" "Fingerprint updated"
        else
            HAS_WARN=1
            row "WARN" "Fingerprint fetch failed"
        fi
    fi
    sleep 1

    # --- Step 4: Spoof settings + security patch ---
    engine_enforce_spoof

    PATCH=""
    [ -f "$MODPATH/sync_patch.sh" ] && PATCH=$(sh "$MODPATH/sync_patch.sh" boot 2>/dev/null)

    pick_pif() {
        for f in "$MODPATH/custom.pif.prop" "$MODPATH/pif.prop" \
                 "$CONFIG_DIR/custom.pif.prop" "$CONFIG_DIR/pif.prop"; do
            [ -s "$f" ] && { echo "$f"; return 0; }
        done
        return 1
    }
    PIF=$(pick_pif)
    MD=$(grep -m1 '^MODEL=' "$PIF" 2>/dev/null | cut -d= -f2-)
    MAN=$(grep -m1 '^MANUFACTURER=' "$PIF" 2>/dev/null | cut -d= -f2-)
    case "$MD" in "$MAN "*|"$MAN"|'') ;; *) [ -n "$MAN" ] && MD="$MAN $MD" ;; esac
    [ -z "$PATCH" ] && PATCH=$(grep -m1 '^SECURITY_PATCH=' "$PIF" 2>/dev/null | cut -d= -f2-)

    ag_on custom_pif || sub "Model : ${MD:-unknown}"
    sub "Patch : ${PATCH:-unknown}"
    sleep 1
fi

# --- Restart PI ---
if command -v ag_killpi >/dev/null 2>&1; then
    ag_killpi
else
    am force-stop com.android.vending >/dev/null 2>&1
    am kill com.google.android.gms >/dev/null 2>&1
    killall -9 com.google.android.gms.unstable com.android.vending com.android.vending:background com.android.vending:quick_launch >/dev/null 2>&1
fi
row "GMS" "Play Services & Store restarted"

# --- Done ---
echo "$LINE"
if [ "$HAS_WARN" = 1 ]; then
    row "DONE" "Completed with warnings"
else
    row "DONE" "Completed with no errors"
fi

if { [ "$KSU" = "true" ] || [ "$APATCH" = "true" ]; } \
   && [ "$KSU_NEXT" != "true" ] && [ "$WKSU" != "true" ] && [ "$MMRL" != "true" ]; then
    sleep 2
fi
