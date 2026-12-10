#!/usr/bin/env bash
# Speeds up an X9 Turbo (Allwinner, Android 12) without uninstalling anything: every app change is
# `pm disable-user`, so --restore brings it all back.
#
#   TV_HOST=192.168.1.50 boxes/x9-turbo/optimize.sh            # turn off the apps in debloat.txt
#   TV_HOST=192.168.1.50 EXTRAS=1 boxes/x9-turbo/optimize.sh   # also extras.txt, location off, apps compiled
#   TV_HOST=192.168.1.50 boxes/x9-turbo/optimize.sh --restore  # undo all of it
#
# Another box? Copy this folder to boxes/<your-box>/ and edit the lists (see CONTRIBUTING.md).
set -euo pipefail
: "${TV_HOST:?set TV_HOST to the box IP, e.g. TV_HOST=192.168.1.50}"
HERE="$(cd "$(dirname "$0")" && pwd)"
ADB="adb -s $TV_HOST:5555"
adb connect "$TV_HOST:5555" >/dev/null
list() { grep -vE '^\s*(#|$)' "$1"; }

if [ "${1:-}" = "--restore" ]; then
  for p in $(list "$HERE/debloat.txt") $(list "$HERE/extras.txt"); do $ADB shell pm enable "$p" >/dev/null 2>&1 || true; done
  $ADB shell settings put secure location_mode 3
  for p in com.gathin.tvhome org.smarttube.stable org.xbmc.kodi; do $ADB shell cmd package compile --reset "$p" >/dev/null 2>&1 || true; done
  echo "Restored. Reboot the box to finish: $ADB reboot"
  exit 0
fi

PKGS=$(list "$HERE/debloat.txt")
[ -n "${EXTRAS:-}" ] && PKGS="$PKGS $(list "$HERE/extras.txt")"
for p in $PKGS; do
  out=$($ADB shell pm disable-user --user 0 "$p" 2>&1 || true)
  case "$out" in *"new state: disabled"*) echo "off   $p";; *) echo "skip  $p (not on this box)";; esac
done
if [ -n "${EXTRAS:-}" ]; then
  $ADB shell settings put secure location_mode 0
  # Apps start faster compiled ahead of time; a reinstall undoes it for that app.
  for p in com.gathin.tvhome org.smarttube.stable org.xbmc.kodi; do
    $ADB shell cmd package compile -m speed -f "$p" >/dev/null 2>&1 && echo "fast  $p" || true
  done
  $ADB shell sm idle-maint run >/dev/null 2>&1 || true
fi
echo "Done. Undo any time: TV_HOST=$TV_HOST $0 --restore"
