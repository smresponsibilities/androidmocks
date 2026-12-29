#!/usr/bin/env bash
# Sourced only by the disposable Android Studio guests. The real keyboard
# still has to be attested through an Android input-method window.
with_studio_guest_keyboard() (
  local serial="$1" receipt="$2" key=show_ime_with_hard_keyboard prior actual rc=0
  shift 2
  guest_setting() { timeout -k 5s 45s adb -s "$serial" shell settings "$@" secure "$key"; }
  read_guest_setting() { guest_setting get | tr -d '\r'; }
  prior="$(read_guest_setting)" || return 1
  case "$prior" in null|0|1) ;; *) echo 'Unexpected guest keyboard setting' >&2; return 1;; esac
  restore_guest_setting() {
    if [[ "$prior" == null ]]; then
      guest_setting delete >/dev/null || return 1
    else
      timeout -k 5s 45s adb -s "$serial" shell settings put secure "$key" "$prior" || return 1
    fi
    actual="$(read_guest_setting)" || return 1
    [[ "$actual" == "$prior" ]] || return 1
    printf 'restored=%s\n' "$actual" >> "$receipt"
  }
  trap 'saved_status=$?; trap - EXIT; restore_guest_setting || exit 1; exit "$saved_status"' EXIT
  printf 'before=%s\n' "$prior" > "$receipt" || return 1
  timeout -k 5s 45s adb -s "$serial" shell settings put secure "$key" 1 || return 1
  actual="$(read_guest_setting)" || return 1
  [[ "$actual" == 1 ]] || return 1
  printf 'during=%s\n' "$actual" >> "$receipt" || return 1
  "$@" || rc=$?
  return "$rc"
)
