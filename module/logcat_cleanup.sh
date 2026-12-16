#!/system/bin/sh
# logcat_cleanup.sh — logcat leak prevention
# Opt out: logcat_cleanup=0 in aegis/config

MODDIR="${MODPATH:-$(dirname "$0")}"
LOG_DIR="$MODDIR/logs"
mkdir -p "$LOG_DIR" 2>/dev/null

LOG_TAG="Aegis"
LOG_FILE="$LOG_DIR/module.log"

log_private() {
  local ts=$(date '+%m-%d %H:%M:%S' 2>/dev/null)
  echo "[$ts] $*" >> "$LOG_FILE" 2>/dev/null
  tail -n 200 "$LOG_FILE" > "$LOG_FILE.tmp" 2>/dev/null && mv "$LOG_FILE.tmp" "$LOG_FILE" 2>/dev/null
}

# --- 1. Suppress our log tags at the source (logd drops them) ---
for t in Aegis Aegis-boot Aegis-hourly Aegis-unify Aegis-proc Aegis-keybox; do
  resetprop "persist.log.tag.$t" S 2>/dev/null
done

rm -f /data/local/tmp/Aegis*.log 2>/dev/null

# --- 2. ANR / tombstone scrub (per-line sed, never full delete) ---
scrub_traces() {
  local changed=0
  local pat='TEESimulator\|Aegis\|libinject\|libTEESimulator\|supervisor'

  for anr in /data/anr/anr_* /data/anr/traces.txt; do
    [ -f "$anr" ] || continue
    grep -q "TEESimulator\|Aegis" "$anr" 2>/dev/null && {
      sed -i "/$pat/d" "$anr" 2>/dev/null
      log_private "sanitized ANR: $anr"
      changed=1
    }
  done

  for tomb in /data/tombstones/tombstone_*; do
    [ -f "$tomb" ] || continue
    grep -q "TEESimulator\|Aegis" "$tomb" 2>/dev/null && {
      sed -i "/$pat/d" "$tomb" 2>/dev/null
      log_private "sanitized tombstone: $tomb"
      changed=1
    }
  done

  [ "$changed" = 1 ] && log_private "traces scrubbed"
}

# --- 3. Periodic scrub daemon ---
{
  while true; do
    scrub_traces 2>/dev/null
    sleep 1800
  done
} &

log_private "logcat cleanup initialized"
