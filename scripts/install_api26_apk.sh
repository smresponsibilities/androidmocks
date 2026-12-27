#!/usr/bin/env bash
# Install only a host-verified APK on the disposable Oreo guest. Do not
# turn a hung transport or a false success line into product acceptance.
set -euo pipefail
serial="${1:?Emulator serial required}"
apk="${2:?APK path required}"
role="${3:?APK role required}"
evidence="${4:?Evidence file required}"
[[ "$serial" =~ ^emulator-[0-9]+$ && -s "$apk" ]]
flags=()
case "$role" in
  app) package=com.androidmocks.app ;;
  instrumentation) package=com.androidmocks.app.test; flags=(-t) ;;
  *) exit 2 ;;
esac

: > "$evidence"
say() { printf '%s\n' "$*" | tee -a "$evidence"; }
fail() { say "FAIL $role: $1"; exit "${2:-1}"; }
adb_shell() { timeout -k 5s 30s adb -s "$serial" shell "$@"; }
actual_api="$(adb_shell getprop ro.build.version.sdk | tr -d '\r')" || fail 'could not query guest API'
[[ "$actual_api" == 26 ]] || fail 'expected the declared Oreo compatibility guest'

# No retry after ambiguous PackageManager state. Explicit push-install uses
# adb's own staging/cleanup rather than a streamed PackageManager session.
# Separate the cold package budget from 45s UI and logcat commands.
say "apkRole=$role api=26 installMode=push installBudgetSeconds=120"
if timeout -k 5s 120s stdbuf -oL -eL adb -s "$serial" install --no-streaming "${flags[@]}" "$apk" 2>&1 |
    tr -d '\r' | tee -a "$evidence"; then
  :
else
  status=$?
  fail "adb push-install failed (exit $status)" "$status"
fi
[[ "$(grep -Fxc 'Success' "$evidence")" == 1 ]] ||
  fail 'adb did not acknowledge exactly one installation'
if grep -Eiq '^(Failure|Error|adb:.*failed)' "$evidence"; then
  fail 'adb reported a failure alongside its acknowledgement'
fi
installed="$(adb_shell pm path "$package" | tr -d '\r')" || fail 'could not read back the installed package'
[[ "$installed" =~ ^package:/data/app/[a-zA-Z0-9_=./-]+/base\.apk$ && "$installed" != *$'\n'* ]] ||
  fail 'did not find exactly one installed base APK for the required package'
say "installedPackageVerified=$package"
