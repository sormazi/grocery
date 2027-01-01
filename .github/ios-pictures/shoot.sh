#!/bin/bash
set -euo pipefail
APP="$1"
OUT="$2"
PORT="${3:-8787}"
mkdir -p "$OUT"

python3 .github/ios-fake/server.py "$PORT" > /tmp/grocery-fake.log 2>&1 &
FAKE=$!
UDID=""
cleanup() {
  kill "$FAKE" 2>/dev/null || true
  if [ -n "$UDID" ]; then
    xcrun simctl shutdown "$UDID" >/dev/null 2>&1 || true
    xcrun simctl delete "$UDID" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

for _ in $(seq 1 50); do
  if curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1; then break; fi
  sleep 0.2
done
curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null

DEVICE=$(xcrun simctl list devicetypes | grep -oE 'com\.apple\.CoreSimulator\.SimDeviceType\.iPhone[^ )]*' | grep -vE 'Plus|Pro|SE|mini|Air' | head -1)
RUNTIME=$(xcrun simctl list runtimes | grep -oE 'com\.apple\.CoreSimulator\.SimRuntime\.iOS-[0-9-]+' | head -1)
echo "device $DEVICE runtime $RUNTIME"
if [ -z "$DEVICE" ] || [ -z "$RUNTIME" ]; then
  xcrun simctl list devicetypes
  xcrun simctl list runtimes
  echo "no iPhone simulator device or runtime found"
  exit 1
fi
UDID=$(xcrun simctl create "Grocery Pictures" "$DEVICE" "$RUNTIME")
xcrun simctl boot "$UDID"
xcrun simctl bootstatus "$UDID" -b
xcrun simctl status_bar "$UDID" override --time "9:41" --batteryState charged --batteryLevel 100 --wifiBars 3 --cellularBars 4 >/dev/null 2>&1 || true

MEMBER=10000000-0000-4000-8000-000000000001
JOIN=30000000-0000-4000-8000-000000001001

shoot() {
  local state="$1" appearance="$2" size="$3" server="$4"
  local file="$OUT/${state}-${appearance}-${size}.png"
  xcrun simctl ui "$UDID" appearance "$appearance"
  if [ "$size" = "largest" ]; then
    xcrun simctl ui "$UDID" content_size accessibility-extra-extra-extra-large
  else
    xcrun simctl ui "$UDID" content_size large
  fi
  xcrun simctl uninstall "$UDID" app.grocerylist.local >/dev/null 2>&1 || true
  xcrun simctl install "$UDID" "$APP"
  local envs=("SIMCTL_CHILD_GROCERY_PICTURE=$state")
  if [ "$server" = "server" ]; then
    envs+=("SIMCTL_CHILD_GROCERY_TEST_SERVER=http://127.0.0.1:$PORT")
    if [ "$state" = "list-claims" ]; then
      envs+=("SIMCTL_CHILD_GROCERY_TEST_UID=$MEMBER")
    fi
  fi
  env "${envs[@]}" xcrun simctl launch "$UDID" app.grocerylist.local >/dev/null
  if [ "$state" = "join" ]; then
    sleep 1
    xcrun simctl openurl "$UDID" "grocerylist://join/$JOIN"
  fi
  sleep 5
  xcrun simctl io "$UDID" screenshot "$file"
  xcrun simctl terminate "$UDID" app.grocerylist.local >/dev/null 2>&1 || true
  echo "wrote $file"
}

for appearance in light dark; do
  for size in normal largest; do
    shoot sign-in "$appearance" "$size" server
    shoot empty-list "$appearance" "$size" none
    shoot list-claims "$appearance" "$size" server
    shoot join "$appearance" "$size" server
  done
done
ls -la "$OUT"
