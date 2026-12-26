#!/usr/bin/env bash
# Never change page-size compatibility settings on a physical device.
set -euo pipefail
serial="${1:?emulator serial required}"
expected="${2:?expected page size required}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
[[ "$expected" == 4096 || "$expected" == 16384 ]]
adb_cmd() { timeout -k 2s 15s adb -s "$serial" "$@"; }
shell_value() { adb_cmd shell "$@" | tr -d '\r'; }

actual="$(shell_value getconf PAGE_SIZE)"
printf 'expectedPageSizeBytes=%s\nactualPageSizeBytes=%s\n' "$expected" "$actual"
[[ "$actual" == "$expected" ]] || {
  echo 'Wrong guest page size; refusing to install the APKs.' >&2
  exit 1
}
[[ "$expected" == 16384 ]] || exit 0

# The API 36 emulator supplies androidboot.qemu=1; Android init exports it
# under ro.boot.*. Do not accept the legacy ro.kernel.qemu guess.
[[ "$(shell_value getprop ro.boot.qemu)" == 1 ]] || {
  echo '16 KiB compatibility settings may only be changed in the disposable emulator.' >&2
  exit 1
}
# A 16 KiB image alone is insufficient: an incompatible app can otherwise
# load via Android's legacy 4 KiB path. Read back both switches.
linker=bionic.linker.16kb.app_compat.enabled
package_manager=pm.16kb.app_compat.disabled
adb_cmd shell setprop "$linker" false
adb_cmd shell setprop "$package_manager" true
linker_compat="$(shell_value getprop "$linker")"
pm_compat_disabled="$(shell_value getprop "$package_manager")"
printf 'linkerCompatibility=%s\npackageManagerCompatibilityDisabled=%s\n' "$linker_compat" "$pm_compat_disabled"
[[ "$linker_compat" == false && "$pm_compat_disabled" == true ]] || {
  echo 'Backcompat remained enabled or could not be verified; refusing to install.' >&2
  exit 1
}
