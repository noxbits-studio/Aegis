#!/system/bin/sh
# Aegis — centralized storage and config/state helpers.
#
# Storage layout:
#   /data/adb/tricky_store/aegis/
#     config      user settings, key=value
#     state       internal state, key=value (kb_engine, fp_idx, refresh pid, ...)
#     apps.map    per-app keybox + mode overrides
#     packages    user-added target packages
#     spoof.conf  spoof-flag overrides
#     imported    locally imported keybox filenames
#     logs/       autopif.log, action-boot.log, action-reset.log
#     tmp/        downloads in flight (cleared on boot)
#
# Usage:
#   . "$MODPATH/aegis_store.sh"
#   sh aegis_store.sh get auto_fp

AG_CFG_ROOT=${AG_CFG_ROOT:-/data/adb/tricky_store}
AG_DIR="$AG_CFG_ROOT/aegis"
AG_CONF="$AG_DIR/config"
AG_STATE="$AG_DIR/state"
AG_APPS="$AG_DIR/apps.map"
AG_PKGS="$AG_DIR/packages"
AG_SPOOF="$AG_DIR/spoof.conf"
AG_IMPORTED="$AG_DIR/imported"
AG_LOGS="$AG_DIR/logs"
AG_TMP="$AG_DIR/tmp"

ag_init() {
    mkdir -p "$AG_LOGS" "$AG_TMP" 2>/dev/null || :
    chmod 700 "$AG_DIR" "$AG_LOGS" "$AG_TMP" 2>/dev/null || :
    return 0
}

# Recycle Play Store and GMS DroidGuard so a new fingerprint/keybox applies immediately.
ag_killpi() {
    am force-stop com.android.vending >/dev/null 2>&1
    am kill com.google.android.gms >/dev/null 2>&1
    killall -9 com.google.android.gms.unstable com.android.vending com.android.vending:background com.android.vending:quick_launch >/dev/null 2>&1
    return 0
}

# Canonical setting keys in config file order.
AG_KEYS="auto_fp auto_keybox rom_spoof_block spoof_patch_props
         force_patch_props logcat_cleanup prop_unify denylist_gms auto_target hide_rom_markers
         custom_keybox custom_pif patch_system patch_vendor patch_boot interval_sec keybox_url
         adguard_hosts adguard_url"

ag_default() {
    case "$1" in
        auto_fp|auto_keybox|rom_spoof_block|logcat_cleanup|prop_unify|denylist_gms|auto_target) echo 1 ;;
        custom_keybox|custom_pif|spoof_patch_props|force_patch_props|hide_rom_markers|adguard_hosts) echo 0 ;;
        interval_sec) echo 3600 ;;
        keybox_url) echo "https://gist.githubusercontent.com/noxbits-studio/3df96d7fefeb5ce699ed518b1b709fa6/raw" ;;
        adguard_url) echo "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts" ;;
        *) echo "" ;;
    esac
}

# --- key=value helpers ----------------------------------------------------
_kv_get() {
    [ -f "$1" ] || return 0
    sed -n "s/^$2=//p" "$1" 2>/dev/null | head -1
    return 0
}

_kv_set() {
    ag_init
    _kvf="$1"; _kvk="$2"; _kvv="$3"
    [ -f "$_kvf" ] || : > "$_kvf"
    { grep -v "^$_kvk=" "$_kvf" 2>/dev/null; echo "$_kvk=$_kvv"; } > "$_kvf.new" 2>/dev/null &&
        mv -f "$_kvf.new" "$_kvf" 2>/dev/null
    chmod 600 "$_kvf" 2>/dev/null || :
    unset _kvf _kvk _kvv
    return 0
}

_kv_del() {
    [ -f "$1" ] || return 0
    grep -v "^$2=" "$1" 2>/dev/null > "$1.new" || :
    mv -f "$1.new" "$1" 2>/dev/null || :
    return 0
}

# Normalize Gist URLs so pinned commit hashes or legacy filenames never freeze updates.
ag_normalize_keybox_url() {
    _u=$(printf '%s' "$1" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
    [ -n "$_u" ] || { ag_default keybox_url; unset _u; return 0; }
    _def=$(ag_default keybox_url)
    case "$_u" in
        *3df96d7fefeb5ce699ed518b1b709fa6*)
            printf '%s\n' "$_def"
            unset _u _def
            return 0
            ;;
    esac
    # Convert human gist page URL to raw gist URL
    _u=$(printf '%s' "$_u" | sed -E 's#^https?://gist\.github\.com/([^/]+/[^/?#]+).*#https://gist.githubusercontent.com/\1/raw#')
    # Strip 40-char pinned commit hash after /raw/ so updates always fetch latest revision
    _u=$(printf '%s' "$_u" | sed -E 's#(/raw)/[0-9a-fA-F]{40}(/|$)#\1\2#')
    printf '%s\n' "$_u"
    unset _u _def
    return 0
}

# --- settings -------------------------------------------------------------
ag_get() {
    _v=$(_kv_get "$AG_CONF" "$1")
    [ -n "$_v" ] || _v=${2:-$(ag_default "$1")}
    if [ "$1" = "keybox_url" ]; then
        _v=$(ag_normalize_keybox_url "$_v")
    fi
    echo "$_v"
    unset _v
    return 0
}

_proc_start() {
    _ps=$(cat "/proc/$1/stat" 2>/dev/null) || return 0
    _ps=${_ps##*) }
    # shellcheck disable=SC2086
    set -- $_ps
    echo "${20}"
    unset _ps
    return 0
}

ag_notify() {
    _line=$(st_get refresh)
    _p=${_line%% *}
    _t=${_line#* }
    [ "$_t" = "$_p" ] && _t=""
    case "$_p" in ''|*[!0-9]*) unset _line _p _t; return 0 ;; esac
    if [ -n "$_t" ] && [ "$_t" != "$(_proc_start "$_p")" ]; then
        unset _line _p _t; return 0
    fi
    kill -CONT "$_p" 2>/dev/null || :
    unset _line _p _t
    return 0
}

ag_set() {
    _kv_set "$AG_CONF" "$1" "$2"
    ag_seed
    [ "$1" = interval_sec ] && ag_notify
    return 0
}

ag_del() { _kv_del "$AG_CONF" "$1"; }

ag_on() { [ "$(ag_get "$1")" = "1" ]; }

ag_int() {
    _n=$(ag_get "$1"); _min=${2:-0}
    case "$_n" in ''|*[!0-9]*) _n=$(ag_default "$1") ;; esac
    case "$_n" in ''|*[!0-9]*) _n=$_min ;; esac
    [ "$_n" -lt "$_min" ] && _n=$_min
    echo "$_n"
    unset _n _min
    return 0
}

ag_seed() {
    ag_init
    for _k in $AG_KEYS; do
        printf '%s=%s\n' "$_k" "$(ag_get "$_k")"
    done > "$AG_CONF.new" 2>/dev/null && mv -f "$AG_CONF.new" "$AG_CONF" 2>/dev/null
    chmod 600 "$AG_CONF" 2>/dev/null || :
    unset _k
    return 0
}

# --- internal state -------------------------------------------------------
st_get() { _kv_get "$AG_STATE" "$1"; }
st_set() { _kv_set "$AG_STATE" "$1" "$2"; }
st_del() { _kv_del "$AG_STATE" "$1"; }

_kv_set_multi() {
    ag_init
    _kvf="$1"; shift
    [ -f "$_kvf" ] || : > "$_kvf"
    _pat=""; _add=""
    while [ "$#" -ge 2 ]; do
        _pat="${_pat:+$_pat|}^$1="
        _add="$_add$1=$2
"
        shift 2
    done
    [ -n "$_pat" ] || return 0
    { grep -vE "$_pat" "$_kvf" 2>/dev/null; printf '%s' "$_add"; } > "$_kvf.new" 2>/dev/null &&
        mv -f "$_kvf.new" "$_kvf" 2>/dev/null
    chmod 600 "$_kvf" 2>/dev/null || :
    unset _kvf _pat _add
    return 0
}
ag_set_multi() { _kv_set_multi "$AG_CONF" "$@"; ag_seed; }
st_set_multi() { _kv_set_multi "$AG_STATE" "$@"; }

# --- scratch space --------------------------------------------------------
ag_tmp() { ag_init; echo "$AG_TMP/$1"; }

# --- command line ---------------------------------------------------------
ag_cli() {
    case "${1:-}" in
        get)        ag_get "$2" "$3" ;;
        set)        ag_set "$2" "$3" ;;
        del|unset)  ag_del "$2" ;;
        on)         ag_on "$2" ;;
        int)        ag_int "$2" "$3" ;;
        state-get)  st_get "$2" ;;
        state-set)  st_set "$2" "$3" ;;
        state-del)  st_del "$2" ;;
        path)
            case "$2" in
                dir) echo "$AG_DIR" ;; config) echo "$AG_CONF" ;; state) echo "$AG_STATE" ;;
                apps) echo "$AG_APPS" ;; packages) echo "$AG_PKGS" ;; spoof) echo "$AG_SPOOF" ;;
                imported) echo "$AG_IMPORTED" ;; logs) echo "$AG_LOGS" ;; tmp) echo "$AG_TMP" ;;
                *) echo "$AG_DIR" ;;
            esac ;;
        dump)
            for _k in $AG_KEYS; do echo "$_k=$(ag_get "$_k")"; done ;;
        reload)     ag_notify ;;
        migrate|seed) ag_init; ag_seed ;;
        init)       ag_init ;;
    esac
}

case "$0" in *aegis_store.sh) ag_cli "$@" ;; esac
