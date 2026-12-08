#!/bin/bash
# Tests for hooks/theme-set.d/05-shell-profile. Plain bash; each test runs in
# its own temp dir with stubbed lock/notify commands. Never touches the real
# shell.json.
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
HOOK="$HERE/../hooks/theme-set.d/05-shell-profile"
REAL_SHELL_JSON="$HOME/.config/omarchy/shell.json"
PASS=0 FAIL=0

setup() {
  T=$(mktemp -d)
  export VARG_SHELL_JSON="$T/shell.json"
  export VARG_PROFILES_DIR="$T/profiles"
  export VARG_STATE_FILE="$T/state/shell-profile"
  export VARG_SETTLE=0
  export VARG_VERIFY_SETTLE=0.6
  export VARG_LOCK_TIMEOUT=1
  export VARG_DESIGN_WAIT=1
  export VARG_THEME_NAME_FILE="$T/theme.name"
  mkdir -p "$VARG_PROFILES_DIR" "$T/state"
  # Stub lock IPC: `design` prints the current design; setDesign records it.
  echo card >"$T/lock-current"
  cat >"$T/lock" <<EOF
#!/bin/bash
echo "\$*" >>"$T/lock.log"
case "\$1" in
  design)
    [ -e "$T/lock-hang" ] && sleep 30
    cat "$T/lock-current" ;;
  setDesign)
    echo "\$2" >"$T/lock-current"
    # Like the shell: persist the design inline, asynchronously, writing the
    # whole config it still holds in memory.
    if [ -e "$T/lock-late-write" ]; then
      mem=\$(cat "$T/shell.json")
      ( sleep 0.3; printf '%s\\n' "\$mem" | jq --arg d "\$2" '(.plugins[]? | select(.id == "io.github.sirjul1337.lock-explorer") | .design) = \$d' >"$T/late.tmp" && mv -f "$T/late.tmp" "$T/shell.json" ) &
    fi ;;
esac
EOF
  cat >"$T/notify" <<EOF
#!/bin/bash
echo "\$*" >>"$T/notify.log"
EOF
  chmod +x "$T/lock" "$T/notify"
  export VARG_LOCK_CMD="$T/lock"
  export VARG_NOTIFY_CMD="$T/notify"
  cp "$REAL_SHELL_JSON" "$VARG_SHELL_JSON"
  jq '{bar,plugins,disabledPlugins,cloneSourceRestores} | with_entries(select(.value != null))' \
    "$VARG_SHELL_JSON" >"$VARG_PROFILES_DIR/default.json"
  jq '.bar.id = "balazsorban44.varg-bar" | .bar.layout = {center: [{id: "balazsorban44.varg-slab"}]}
      | .plugins = [{id: "balazsorban44.navbar-wolf"}] | .["x-lockDesign"] = "my-varg"' \
    "$VARG_PROFILES_DIR/default.json" >"$VARG_PROFILES_DIR/varg.json"
}
teardown() { rm -rf "$T"; }
sha() { sha256sum <"$1" | cut -d' ' -f1; }
# Like omarchy-theme-set: the theme name is recorded before the hook runs.
hook() { echo "$1" >"$VARG_THEME_NAME_FILE"; bash "$HOOK" "$@"; }

check() { # check <test-name> <condition-description> <command...>
  local name=$1 desc=$2; shift 2
  if "$@"; then return 0; fi
  echo "  ✗ $name: $desc"; return 1
}

run() {
  local name=$1
  setup
  if "$name"; then echo "PASS $name"; PASS=$((PASS + 1)); else echo "FAIL $name"; FAIL=$((FAIL + 1)); fi
  teardown
}

test_default_to_default_noop() {
  local before; before=$(sha "$VARG_SHELL_JSON")
  hook tokyo-night && hook ulf || return 1
  check "$FUNCNAME" "sha unchanged" [ "$(sha "$VARG_SHELL_JSON")" = "$before" ]
}

test_roundtrip_byte_identical() {
  local before; before=$(sha "$VARG_SHELL_JSON")
  hook varg && hook ulf || return 1
  check "$FUNCNAME" "sha equals original after varg -> ulf" [ "$(sha "$VARG_SHELL_JSON")" = "$before" ]
}

test_varg_applies_keys() {
  local idle; idle=$(jq -c .idle "$VARG_SHELL_JSON")
  hook varg || return 1
  check "$FUNCNAME" "bar from varg profile" [ "$(jq -c .bar "$VARG_SHELL_JSON")" = "$(jq -c .bar "$VARG_PROFILES_DIR/varg.json")" ] &&
    check "$FUNCNAME" "idle untouched" [ "$(jq -c .idle "$VARG_SHELL_JSON")" = "$idle" ] &&
    check "$FUNCNAME" "x-lockDesign not written" [ "$(jq 'has("x-lockDesign")' "$VARG_SHELL_JSON")" = false ] &&
    check "$FUNCNAME" "state names varg" [ "$(cat "$VARG_STATE_FILE")" = varg ]
}

test_lock_design_switch() {
  hook varg || return 1
  check "$FUNCNAME" "setDesign my-varg on enter" grep -qx "setDesign my-varg" "$T/lock.log" || return 1
  hook ulf || return 1
  check "$FUNCNAME" "setDesign card on leave" grep -qx "setDesign card" "$T/lock.log"
}

test_lock_rescans_before_set() {
  hook varg || return 1
  check "$FUNCNAME" "rescanDesigns runs before setDesign" \
    [ "$(grep -nx 'rescanDesigns' "$T/lock.log" | head -1 | cut -d: -f1)" -lt "$(grep -nx 'setDesign my-varg' "$T/lock.log" | cut -d: -f1)" ] 2>/dev/null
}

test_lock_empty_query_restores_default() {
  : >"$T/lock-current" # the lock answers nothing (e.g. a quiet IPC call)
  hook varg && hook ulf || return 1
  check "$FUNCNAME" "falls back to card on leave" grep -qx "setDesign card" "$T/lock.log"
}

test_stale_hook_follows_current_theme() {
  local before; before=$(sha "$VARG_SHELL_JSON")
  hook varg && hook ulf || return 1
  bash "$HOOK" varg || return 1 # a late hook from an older switch; theme is ulf
  check "$FUNCNAME" "shell.json still Ulf's" [ "$(sha "$VARG_SHELL_JSON")" = "$before" ] &&
    check "$FUNCNAME" "state default" [ "$(cat "$VARG_STATE_FILE")" = default ]
}

test_late_shell_write_is_reverted() {
  touch "$T/lock-late-write"
  hook varg || return 1
  sleep 0.5
  check "$FUNCNAME" "bar is Varg's after the shell's late write" \
    [ "$(jq -c .bar "$VARG_SHELL_JSON")" = "$(jq -c .bar "$VARG_PROFILES_DIR/varg.json")" ]
}

test_missing_prev_profile_keeps_default() {
  local dflt; dflt=$(sha "$VARG_PROFILES_DIR/default.json")
  hook varg || return 1
  rm -f "$VARG_PROFILES_DIR/varg.json"
  hook ulf || return 1
  check "$FUNCNAME" "default.json untouched" [ "$(sha "$VARG_PROFILES_DIR/default.json")" = "$dflt" ]
}

test_lock_ipc_timeout() {
  touch "$T/lock-hang"
  local start=$SECONDS
  hook varg || return 1
  check "$FUNCNAME" "finishes despite a hung lock call" [ $((SECONDS - start)) -lt 8 ]
}

test_edits_persist_per_theme() {
  jq '.bar.position = "bottom"' "$VARG_SHELL_JSON" >"$T/x" && mv "$T/x" "$VARG_SHELL_JSON"
  hook varg && hook ulf || return 1
  check "$FUNCNAME" "ulf edit survives" [ "$(jq -r .bar.position "$VARG_SHELL_JSON")" = bottom ] &&
    check "$FUNCNAME" "ulf edit stored in default" [ "$(jq -r .bar.position "$VARG_PROFILES_DIR/default.json")" = bottom ] || return 1
  hook varg || return 1
  jq '.bar.position = "left"' "$VARG_SHELL_JSON" >"$T/x" && mv "$T/x" "$VARG_SHELL_JSON"
  hook ulf || return 1
  check "$FUNCNAME" "varg edit stored in varg" [ "$(jq -r .bar.position "$VARG_PROFILES_DIR/varg.json")" = left ] &&
    check "$FUNCNAME" "varg edit not in default" [ "$(jq -r .bar.position "$VARG_PROFILES_DIR/default.json")" = bottom ] &&
    check "$FUNCNAME" "varg profile keeps x-lockDesign" [ "$(jq -r '.["x-lockDesign"]' "$VARG_PROFILES_DIR/varg.json")" = my-varg ]
}

test_invalid_json_untouched() {
  printf '{bad' >"$VARG_SHELL_JSON"
  hook varg; local rc=$?
  check "$FUNCNAME" "exit 0" [ $rc -eq 0 ] &&
    check "$FUNCNAME" "file untouched" [ "$(cat "$VARG_SHELL_JSON")" = '{bad' ] &&
    check "$FUNCNAME" "user notified" [ -s "$T/notify.log" ]
}

test_concurrent_switches() {
  hook varg & hook ulf & wait
  local state keys; state=$(cat "$VARG_STATE_FILE" 2>/dev/null)
  check "$FUNCNAME" "state file written" [ -n "$state" ] || return 1
  keys=$(jq -cS '{bar,plugins,disabledPlugins,cloneSourceRestores} | with_entries(select(.value != null))' "$VARG_SHELL_JSON")
  local want; want=$(cat "$VARG_THEME_NAME_FILE"); [ "$want" = varg ] || want=default
  check "$FUNCNAME" "last theme picked wins ($want)" [ "$state" = "$want" ] || return 1
  check "$FUNCNAME" "shell.json matches the profile named in state ($state)" \
    [ "$keys" = "$(jq -cS 'del(.["x-lockDesign"])' "$VARG_PROFILES_DIR/$state.json")" ]
}

for t in test_default_to_default_noop test_roundtrip_byte_identical test_varg_applies_keys \
  test_lock_design_switch test_lock_rescans_before_set test_lock_empty_query_restores_default test_stale_hook_follows_current_theme test_late_shell_write_is_reverted test_missing_prev_profile_keeps_default test_lock_ipc_timeout test_edits_persist_per_theme test_invalid_json_untouched test_concurrent_switches; do
  run "$t"
done
echo "$PASS passed, $FAIL failed"
[ "$FAIL" -eq 0 ]
