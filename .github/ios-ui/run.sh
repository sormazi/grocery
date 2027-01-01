#!/bin/bash
set -euo pipefail
PORT="${1:-8787}"
mkdir -p out

python3 .github/ios-fake/server.py "$PORT" > /tmp/grocery-ui-fake.log 2>&1 &
FAKE=$!
UDID=""
cleanup() {
  kill "$FAKE" 2>/dev/null || true
  if [ -n "$UDID" ]; then
    xcrun simctl shutdown "$UDID" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

for _ in $(seq 1 50); do
  if curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null 2>&1; then break; fi
  sleep 0.2
done
curl -fsS "http://127.0.0.1:$PORT/health" >/dev/null

UDID=$(xcrun simctl list devices available | grep -E '^[[:space:]]+iPhone' | head -1 | grep -oE '[0-9A-F]{8}-[0-9A-F-]{27}' || true)
echo "device $UDID"
if [ -z "$UDID" ]; then
  xcrun simctl list devices available
  echo "no available iPhone simulator found"
  exit 1
fi
xcrun simctl boot "$UDID"
xcrun simctl bootstatus "$UDID" -b
xcrun simctl ui "$UDID" appearance light >/dev/null 2>&1 || true
xcrun simctl ui "$UDID" content_size large >/dev/null 2>&1 || true

set +e
xcodebuild -project iOS/Grocery.xcodeproj -scheme Grocery -configuration Debug \
  -destination "id=$UDID" -derivedDataPath build \
  -only-testing:GroceryUITests/GroceryUITests test > out/ui.txt 2>&1
status=$?
set -e
tail -120 out/ui.txt
if [ "$status" -ne 0 ]; then
  msg=$(python3 -c "text=open('out/ui.txt').read(); lines=[l for l in text.splitlines() if 'error:' in l or 'failed' in l.lower() or 'XCTAssert' in l] or text.splitlines()[-25:]; print('%0A'.join(lines[-25:]).replace('%','%25'))")
  echo "::error title=iOS UI tests failed::$msg"
  exit "$status"
fi
