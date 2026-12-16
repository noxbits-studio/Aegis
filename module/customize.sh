# shellcheck disable=SC2034
SKIPUNZIP=1
MIN_SDK=29
CONFIG_DIR=/data/adb/tricky_store

if [ "$BOOTMODE" != true ]; then
  abort "install from a root manager, not recovery"
fi
if [ "$KSU" = true ] && [ "$KSU_VER_CODE" -lt 10670 ]; then
  abort "please update KernelSU + manager first"
fi

case "$ARCH" in
  arm64) ABI_DIR="arm64-v8a" ;;
  arm)   ABI_DIR="armeabi-v7a" ;;
  x64)   ABI_DIR="x86_64" ;;
  x86)   ABI_DIR="x86" ;;
  *)     abort "unsupported arch: $ARCH" ;;
esac

[ "$API" -lt "$MIN_SDK" ] && abort "needs Android 10+ (SDK $MIN_SDK)"

VERSION=$(grep_prop version "${TMPDIR}/module.prop")
# read the name from module.prop so the -inject build shows "[inject]" here too
NAME=$(grep_prop name "${TMPDIR}/module.prop")
# rm -f first: busybox unzip opens an existing target with O_TRUNC, and that fails
# with ETXTBSY ("Text file busy") when the file is a binary still running from an
# in-place upgrade. Unlinking a running binary is allowed (the process keeps its
# old inode), so the fresh copy then lands as a new file.
install_file() {
  rm -f "$2/${1##*/}" 2>/dev/null
  unzip -qqjo "$ZIPFILE" "$1" -d "$2" || abort "extract failed: $1"
}

# busybox "mkdir -p /abs/path" walks the path from the root and issues mkdir("/")
# as its first step. On a healthy system that returns EEXIST and is ignored; inside
# a broken KernelSU-Next install sandbox (no /dev/tmp, chcon on /dev/tmp failing)
# the very same call returns EINVAL, which busybox treats as fatal -- so mkdir -p
# aborts and the directory is never created. That is the "mkdir: can't create
# directory '/': Invalid argument" + missing bin/<abi> install failure. Create each
# component with a plain mkdir instead: a single mkdir() on the full path that never
# touches "/", skipping levels that already exist. Returns ok only if the dir ends
# up present.
mkdirp() {
  case "$1" in /*) _acc="" ;; *) _acc="." ;; esac
  oIFS="$IFS"; IFS=/
  for _seg in $1; do
    [ -n "$_seg" ] || continue
    _acc="$_acc/$_seg"
    [ -d "$_acc" ] || mkdir "$_acc" 2>/dev/null
  done
  IFS="$oIFS"
  [ -d "$1" ]
}

ui_print "${NAME:-Aegis} $VERSION"
ui_print "Aegis Play Integrity Module"
ui_print ""

# stop anything that might be holding our lib files (upgrade-in-place). The
# list is a superset across both engines — killing an absent process is a no-op.
for proc in TEESimulator supervisor daemon ta-enhanced TrickyStoreOSS; do
  for pid in $(pidof "$proc" 2>/dev/null); do kill -9 "$pid" 2>/dev/null; done
done
pkill -9 -f TEESimulator 2>/dev/null || true

# --- conflict cleanup ----------------------------------------------------
# Keystore / TEE / target-list / prop modules always conflict with the
# attestation engine. The PIF-family (Build spoof) only conflicts with a line
# that bundles its own PlayIntegrityFork — the PIF-less "Lite" line ships none and
# is meant to run alongside the user's own PIF, so Lite does NOT remove them.
CONFLICT_LIST="tricky_store_v2 TrickyStore \
  tee_simulator TEESimulator TEESimulator-RS teesim \
  safetynet-fix Universal_SafetyNet_Fix \
  MagiskHidePropsConf \
  TA_utl tricky_addon TA_enhanced tsupport-advance \
  Yurikey specter"
case "$NAME" in
  *"[Lite]"*) ui_print "- Lite build — keeping any standalone PlayIntegrityFork" ;;
  *) CONFLICT_LIST="$CONFLICT_LIST playintegrityfix playintegrityfork play_integrity_fix playcurl playcurlNEXT pif_strong pif_force" ;;
esac
CONFLICTS=0
for c in $CONFLICT_LIST ; do
  cp_dir="/data/adb/modules/$c"
  if [ -d "$cp_dir" ] && [ "$(basename "$cp_dir")" != "$(basename "$MODPATH")" ]; then
    CONFLICTS=$((CONFLICTS+1))
    [ -f "$cp_dir/uninstall.sh" ] && sh "$cp_dir/uninstall.sh" 2>/dev/null || true
    touch "$cp_dir/disable" "$cp_dir/remove"
    rm -rf "$cp_dir" 2>/dev/null
  fi
  [ -d "/data/adb/modules_update/$c" ] && rm -rf "/data/adb/modules_update/$c" 2>/dev/null
done
# A full keystore/attestation toolkit (author MeowDump) ships under the SAME id as
# osm0sis PlayIntegrityFork (playintegrityfix). The Lite line keeps the plain Fork
# but must still drop that toolkit (it fights the engine), told apart by module.prop.
_ib=/data/adb/modules/playintegrityfix
if [ -d "$_ib" ] && [ "$(basename "$_ib")" != "$(basename "$MODPATH")" ] \
   && grep -qiE 'MeowDump|webuiIcon|ntegrity.?[Bb]ox' "$_ib/module.prop" 2>/dev/null; then
  CONFLICTS=$((CONFLICTS+1))
  [ -f "$_ib/uninstall.sh" ] && sh "$_ib/uninstall.sh" 2>/dev/null || true
  touch "$_ib/disable" "$_ib/remove"
  rm -rf "$_ib" /data/adb/modules_update/playintegrityfix 2>/dev/null
  ui_print "- removed a conflicting keystore module (playintegrityfix id)"
fi
if [ $CONFLICTS -eq 0 ]; then
  ui_print "no conflicting modules"
else
  ui_print "removed $CONFLICTS conflicting module(s)"
fi

# --- extract our scripts + configs ---------------------------------------
# engine.sh first: it names the upstream files this build's Play Integrity
# engine needs ($ENGINE_FILES). Everything else here is engine-neutral.
install_file "engine.sh" "$MODPATH"
# shellcheck source=/dev/null
. "$MODPATH/engine.sh"

for f in module.prop service.sh post-fs-data.sh action.sh \
         uninstall.sh common_func.sh aegis_store.sh sepolicy.rule \
         keybox_fetch.sh build_target_txt.sh description.txt \
         rom_spoof_block.sh conflict_scan.sh sync_patch.sh beta_pif.sh \
         denylist.sh \
         logcat_cleanup.sh collect_logs.sh \
         import_pif.sh reapply_spoof.sh reset_defaults.sh \
         target.txt daemon \
         $ENGINE_FILES ; do
  install_file "$f" "$MODPATH"
done

# lite_pif_sync.sh is only used on the Lite line (ENGINE=none), where the user's
# own standalone PIF provides the fingerprint/spoof flags. The Fork/inject lines
# bundle their own engine and never call it, so it ships in the Lite zip only.
[ "$ENGINE" = none ] && install_file "lite_pif_sync.sh" "$MODPATH"

# module banner shown by the root manager (module.prop -> banner=.../banner.png)
if unzip -l "$ZIPFILE" 2>/dev/null | grep -q "^.*banner\.png"; then
  install_file "banner.png" "$MODPATH"
  chmod 644 "$MODPATH/banner.png" 2>/dev/null
fi

# --- attestation engine (TEESimulator-RS | TrickyStoreOSS) ----------------
# The per-engine install steps live in attest.sh, which build.sh generates from
# attest/<engine>.sh. It runs with $ABI_DIR / $ARCH / $ZIPFILE / $MODPATH and
# install_file() + ui_print() in scope, and installs that engine's binaries.
install_file "attest.sh" "$MODPATH"
# shellcheck source=/dev/null
. "$MODPATH/attest.sh"
attest_install

# --- PIF zygisk + dex ----------------------------------------------------
# Ship whatever ABIs upstream built. PlayIntegrityFork covers all four;
# PlayIntegrityFix inject-s is ARM-only, so on x86 that build has no zygisk to
# install — the TEE half still runs, the Play Integrity spoof can't, and the
# install says so rather than half-working in silence.
#
# A PIF-less "Lite" line (engine.sh sets ENGINE=none) ships no zygisk and no
# classes.dex at all — only the TEE/TSOSS attestation + keybox fetcher. Skip the
# whole Play Integrity install for it.
if [ "$ENGINE" = "none" ]; then
  ui_print "PIF-less build — hardware attestation + keybox only"
  ui_print "no Play Integrity fingerprint spoof in this build"
else
mkdirp "$MODPATH/zygisk"
ZN=0
for z in arm64-v8a armeabi-v7a x86 x86_64; do
  if unzip -l "$ZIPFILE" 2>/dev/null | grep -q "zygisk/$z.so"; then
    unzip -qqo "$ZIPFILE" "zygisk/$z.so" -d "$MODPATH" 2>/dev/null
    ZN=$((ZN+1))
  fi
done
install_file "classes.dex" "$MODPATH"

HAS_ZYGISK_SO=0
[ -f "$MODPATH/zygisk/$ABI_DIR.so" ] && HAS_ZYGISK_SO=1

if [ $HAS_ZYGISK_SO -eq 0 ]; then
  ui_print "⚠️ no PIF zygisk for $ABI_DIR ($ENGINE_NAME is ARM-only)"
  ui_print "⚠️ TEE works, Play Integrity spoof won't"
  ui_print "⚠️ use the default build for $ABI_DIR"
# --- Zygisk provider check — PIF's zygisk needs a Zygisk host --------------
# The common silent-failure setup is Zygisk-less KernelSU: KSU has NO built-in
# Zygisk, so without ZygiskNext / ReZygisk the PIF spoof never loads and STRONG
# quietly fails. Magisk / APatch ship (or host) Zygisk themselves. Warn only on
# the real footgun to avoid false alarms.
elif [ "$KSU" = "true" ] \
     && [ ! -d /data/adb/modules/zygisksu ] && [ ! -d /data/adb/modules/rezygisk ] \
     && [ ! -d /data/adb/modules/neozygisk ]; then
  ui_print "⚠️ KernelSU without Zygisk Next / ReZygisk / NeoZygisk"
  ui_print "⚠️ install one or PIF spoof won't load (no STRONG)"
else
  ui_print "zygisk found"
fi
fi

# --- agfetch native HTTPS fetcher (arm devices only; TLS fallback for CDNs)
if mkdirp "$MODPATH/bin/$ABI_DIR" \
   && unzip -l "$ZIPFILE" 2>/dev/null | grep -q "bin/$ABI_DIR/agfetch"; then
  rm -f "$MODPATH/bin/$ABI_DIR/agfetch" 2>/dev/null
  if unzip -qqo "$ZIPFILE" "bin/$ABI_DIR/agfetch" -d "$MODPATH"; then
    chmod 755 "$MODPATH/bin/$ABI_DIR/agfetch"
  else
    ui_print "⚠️ agfetch extract failed — HTTPS fetch fallback off (core unaffected)"
  fi
fi

chmod 755 "$MODPATH/daemon" "$MODPATH/supervisor" "$MODPATH/inject" \
          "$MODPATH"/*.sh 2>/dev/null

# --- /data/adb/tricky_store config ----------------------------------------
mkdirp "$CONFIG_DIR"

if [ -f "$MODPATH/aegis_store.sh" ]; then
  MODPATH="$MODPATH" sh "$MODPATH/aegis_store.sh" init 2>/dev/null
  MODPATH="$MODPATH" sh "$MODPATH/aegis_store.sh" seed 2>/dev/null
  ui_print "settings: $CONFIG_DIR/aegis/"
fi

if [ "${ENGINE:-none}" != "none" ] && [ -s "$CONFIG_DIR/custom.pif.prop" ] && \
   grep -q '^custom_pif=1' "$CONFIG_DIR/aegis/config" 2>/dev/null; then
  if engine_install_pif "$CONFIG_DIR/custom.pif.prop" 2>/dev/null; then
    ui_print "imported fingerprint restored"
  fi
fi
if [ -f "$CONFIG_DIR/keybox.xml" ]; then
  ui_print "keybox kept ($(wc -c < "$CONFIG_DIR/keybox.xml") bytes)"
else
  # No keybox yet: seed the upstream demo keybox so the engine has a file to
  # load. It is public, so it never reaches STRONG on its own — Action fetches
  # the real one from the mirror (and says so when it cannot).
  install_file "keybox.xml" "$CONFIG_DIR"
  ui_print "demo keybox seeded — the real one is fetched on first boot"
fi

# target.txt is (re)built on boot (service.sh) and on every [Action] tap — just
# drop a default seed here so TrickyStore has something to read on first boot.
[ -f "$CONFIG_DIR/target.txt" ] || install_file "target.txt" "$CONFIG_DIR"

if [ ! -f "$CONFIG_DIR/hbk" ]; then
  head -c 32 /dev/random > "$CONFIG_DIR/hbk"
  chmod 600 "$CONFIG_DIR/hbk"
fi
rm -f "$CONFIG_DIR/tee_status.txt" "$CONFIG_DIR/tee_status" 2>/dev/null

# --- bundled Aegis app ---------------------------------------------------
# A failed app install must not abort the module itself.
if unzip -l "$ZIPFILE" 2>/dev/null | grep -qE '(^|[[:space:]])aegis\.apk$'; then
  ui_print "- installing bundled Aegis app..."
  install_file "aegis.apk" "$TMPDIR"
  _apk="$TMPDIR/aegis.apk"
  _apk_sz=$(wc -c < "$_apk" 2>/dev/null | tr -d ' \t\r\n')
  _app_rc=1
  _app_out=""
  if [ -n "$_apk_sz" ] && [ "$_apk_sz" -gt 0 ] 2>/dev/null; then
    _app_out=$(pm install -r -d -S "$_apk_sz" < "$_apk" 2>&1)
    _app_rc=$?
  fi
  if [ "$_app_rc" -ne 0 ]; then
    _tmp_apk="/data/local/tmp/aegis_install.apk"
    cp -f "$_apk" "$_tmp_apk" 2>/dev/null
    chmod 644 "$_tmp_apk" 2>/dev/null
    _app_out=$(pm install -r -d "$_tmp_apk" 2>&1)
    _app_rc=$?
    if [ "$_app_rc" -ne 0 ] && command -v cmd >/dev/null 2>&1; then
      _app_out=$(cmd package install -r -d -S "$_apk_sz" < "$_apk" 2>&1)
      _app_rc=$?
    fi
    rm -f "$_tmp_apk" 2>/dev/null
  fi
  rm -f "$_apk" 2>/dev/null
  if [ "$_app_rc" -eq 0 ]; then
    ui_print "- Aegis app installed"
  else
    [ -n "$_app_out" ] && ui_print "! $_app_out"
    ui_print "! module is fine; install the app manually"
  fi
fi

ui_print ""
ui_print "installed. reboot, then tap [Action] to refresh."
ui_print ""
