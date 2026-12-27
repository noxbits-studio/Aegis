#!/system/bin/sh
# Aegis — keybox auto-fetch directly from raw Gist XML.
#
# Exit codes:
#   0  keybox updated (new content written)
#   2  no change (already up to date / custom_keybox active)
#   1  fetch / verify failed (existing keybox preserved)

DEFAULT_KEY_URL="https://gist.githubusercontent.com/noxbits-studio/3df96d7fefeb5ce699ed518b1b709fa6/raw"

CONFIG_DIR=/data/adb/tricky_store
TARGET="$CONFIG_DIR/keybox.xml"
MODPATH="${MODPATH:-/data/adb/modules/tricky_store}"

log() { echo "keybox_fetch: $*"; }

if [ -f "$MODPATH/aegis_store.sh" ]; then
    . "$MODPATH/aegis_store.sh"
else
    log "aegis_store.sh missing - refusing to touch the keybox."
    exit 1
fi

# Custom-keybox mode: user manages keybox.xml locally via Aegis app.
if ag_on custom_keybox; then
    log "custom keybox active — skipping fetch."
    exit 2
fi

RAW_KEY_URL="${KEYBOX_URL:-$(ag_get keybox_url)}"
[ -n "$RAW_KEY_URL" ] || RAW_KEY_URL="$DEFAULT_KEY_URL"
if command -v ag_normalize_keybox_url >/dev/null 2>&1; then
    KEY_URL=$(ag_normalize_keybox_url "$RAW_KEY_URL")
else
    KEY_URL="$RAW_KEY_URL"
    case "$KEY_URL" in
        *3df96d7fefeb5ce699ed518b1b709fa6*)
            KEY_URL="$DEFAULT_KEY_URL" ;;
        */raw/*)
            KEY_URL=$(printf '%s' "$KEY_URL" | sed -E 's#(/raw)/[0-9a-fA-F]{40}(/|$)#\1\2#') ;;
    esac
fi
if [ -z "$KEYBOX_URL" ] && [ -n "$KEY_URL" ] && [ "$KEY_URL" != "$RAW_KEY_URL" ]; then
    ag_set keybox_url "$KEY_URL"
fi
if [ -z "$KEY_URL" ]; then
    log "no keybox URL configured — skipping."
    exit 1
fi

# ---- Resolve tools ----
SELF_DIR=$(cd "${0%/*}" 2>/dev/null && pwd)
[ -z "$SELF_DIR" ] && SELF_DIR=/data/adb/modules/tricky_store
case "$(uname -m)" in
    aarch64)        ABI=arm64-v8a ;;
    armv7*|armv8l)  ABI=armeabi-v7a ;;
    x86_64)         ABI=x86_64 ;;
    i?86)           ABI=x86 ;;
    *)              ABI="" ;;
esac
AGFETCH="$SELF_DIR/bin/$ABI/agfetch"
BB=""
for bb in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox /data/adb/ap/bin/busybox \
          /data/adb/modules/busybox-ndk/system/*/busybox "$(command -v busybox 2>/dev/null)"; do
    [ -n "$bb" ] && [ -x "$bb" ] && BB="$bb" && break
done

TO=""
if timeout -k 1 5 true >/dev/null 2>&1; then TO="timeout -k 3"
elif timeout 5 true >/dev/null 2>&1; then TO="timeout"
elif [ -n "$BB" ] && "$BB" timeout -k 1 5 true >/dev/null 2>&1; then TO="$BB timeout -k 3"
elif [ -n "$BB" ] && "$BB" timeout 5 true >/dev/null 2>&1; then TO="$BB timeout"
fi
bounded() { _bs="$1"; shift; if [ -n "$TO" ]; then $TO "$_bs" "$@"; else "$@"; fi; }

run_engine() {
    rm -f "$2"
    case "$1" in
        agfetch) [ -n "$ABI" ] && [ -f "$AGFETCH" ] && { [ -x "$AGFETCH" ] || chmod 0755 "$AGFETCH" 2>/dev/null; } && bounded 90 "$AGFETCH" -T 15 -o "$2" "$3" 2>/dev/null ;;
        bb)      [ -n "$BB" ] && bounded 90 "$BB" wget -q -T 20 -O "$2" "$3" 2>/dev/null ;;
        curl)    command -v curl >/dev/null 2>&1 && bounded 90 curl -fsSL -H "Cache-Control: no-cache" -H "Pragma: no-cache" --connect-timeout 15 --speed-limit 1 --speed-time 20 --max-time 85 -o "$2" "$3" 2>/dev/null ;;
        wget)    command -v wget >/dev/null 2>&1 && bounded 90 wget -q -T 20 -O "$2" "$3" 2>/dev/null ;;
    esac
    [ -s "$2" ]
}

try_fetch() {
    _o="$1"; _u="$2"
    _first=$(st_get kb_engine)
    for _e in "$_first" agfetch bb curl wget; do
        [ -z "$_e" ] && continue
        if run_engine "$_e" "$_o" "$_u"; then
            [ "$_e" != "$_first" ] && st_set kb_engine "$_e"
            return 0
        fi
    done
    return 1
}

SHA256=""
if command -v sha256sum >/dev/null 2>&1; then
    SHA256="sha256sum"
else
    for bb in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox; do
        if [ -x "$bb" ] && echo x | "$bb" sha256sum >/dev/null 2>&1; then
            SHA256="$bb sha256sum"; break
        fi
    done
fi
[ -z "$SHA256" ] && { log "no sha256sum available."; exit 1; }

is_valid_keybox_xml() {
    [ -s "$1" ] || return 1
    _head=$(head -c 4096 "$1" 2>/dev/null)
    case "$_head" in
        *'<!DOCTYPE'*|*'<!doctype'*|*'<html'*|*'<HTML'*) return 1 ;;
    esac
    printf '%s' "$_head" | grep -q "Keybox" && grep -qE '</Keybox>|<AndroidAttestation' "$1" 2>/dev/null
}

# ---- Fetch (with CDN cache-buster, falling back to plain URL) ----
mkdir -p "$CONFIG_DIR"
TMP=$(ag_tmp "keybox.$$")
mkdir -p "$TMP"
trap 'rm -rf "$TMP"' EXIT INT TERM

CB_TS=$(date +%s 2>/dev/null)
case "$KEY_URL" in
    *\?*) FETCH_URL="${KEY_URL}&_cb=${CB_TS:-0}" ;;
    *)    FETCH_URL="${KEY_URL}?_cb=${CB_TS:-0}" ;;
esac

if ! try_fetch "$TMP/raw" "$FETCH_URL" || ! is_valid_keybox_xml "$TMP/raw"; then
    try_fetch "$TMP/raw" "$KEY_URL" || { log "download failed on all engines ($KEY_URL)"; exit 1; }
fi

if [ ! -s "$TMP/raw" ]; then
    log "downloaded file is empty."
    exit 1
fi

# ---- Validate direct XML ----
if is_valid_keybox_xml "$TMP/raw"; then
    cp -f "$TMP/raw" "$TMP/keybox.xml"
else
    log "downloaded payload is not a valid direct keybox XML — discarding."
    exit 1
fi

NEW_XML_HASH=$($SHA256 < "$TMP/keybox.xml" | awk '{print tolower($1)}')
DISK_HASH=""
[ -s "$TARGET" ] && DISK_HASH=$($SHA256 < "$TARGET" | awk '{print tolower($1)}')

# ---- Change detection ----
if [ -n "$DISK_HASH" ] && [ "$DISK_HASH" = "$NEW_XML_HASH" ]; then
    log "already up to date."
    exit 2
fi

# ---- Atomic replace ----
mv -f "$TMP/keybox.xml" "$TARGET" || { log "mv to $TARGET failed."; exit 1; }
chmod 600 "$TARGET"
log "$TARGET updated ($(wc -c < "$TARGET") bytes)."

_md=$(cd "${0%/*}" 2>/dev/null && pwd)
[ -f "$_md/attest.sh" ] || _md=/data/adb/modules/tricky_store
if [ -f "$_md/attest.sh" ]; then
    ( MODPATH="$_md"; . "$_md/attest.sh" 2>/dev/null
      command -v attest_notify >/dev/null 2>&1 && attest_notify ) >/dev/null 2>&1
fi
exit 0
