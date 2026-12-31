#!/usr/bin/env bash
# Assembles one test app from commits on main, without pushing, signing or uploading.
#
#   tools/test-build.sh --version-code 34 --name 1.17-test23 <commit> [<commit> ...]
#
# What it does, in order
#   1. Starts a new branch from origin/main in its own worktree and merges the
#      commits in the order given. If a merge conflicts it stops, names the
#      files, and leaves no worktree, branch or merge behind.
#   2. `testDebugUnitTest checkTour assembleDebug`, twice: once without
#      -PGROCERY_CONVERSATION and once with it. It stops at the first failed run.
#   3. The release app, unsigned, with that version code and name.
#
# Live settings come from the environment only. A setting that is missing is
# printed by name, never its value, and the script warns that an app without
# the Supabase settings cannot share lists.
#
# It never pushes, signs, uploads or deploys, and it does not edit the repository.
# It works on Linux and macOS. On exit it removes the temporary files it made;
# the worktree, branch and APK stay so the result can be inspected. To remove
# them, run the two commands it prints.
#
# The version code must be 34 or higher: 33 is the newest test app.
# If another Gradle build is running it waits, and fails after 15 minutes.
set -eu

usage() {
  cat <<'USAGE'
usage: tools/test-build.sh --version-code N --name NAME <commit> [<commit> ...]

  --version-code N   the Android versionCode for this app (34 or higher)
  --name NAME        the Android versionName (for example 1.17-test23)
  --merge-only       merge the commits and stop, without any build
  commits            commits to merge on top of origin/main, in order

prints: main's commit, the commits merged, test totals, version code, APK path
and SHA-256. Never pushes, signs or uploads.
USAGE
}

die() { printf 'test-build: %s\n' "$*" >&2; exit 1; }

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"

VERSION_CODE=""
VERSION_NAME=""
MERGE_ONLY=0
COMMITS=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --merge-only)    MERGE_ONLY=1; shift ;;
    --version-code) [ "$#" -ge 2 ] || die "--version-code needs a value"; VERSION_CODE="$2"; shift 2 ;;
    --name)         [ "$#" -ge 2 ] || die "--name needs a value"; VERSION_NAME="$2"; shift 2 ;;
    -h|--help)      usage; exit 0 ;;
    --)             shift; break ;;
    -*)             die "unknown option: $1 (try --help)" ;;
    *)              COMMITS+=("$1"); shift ;;
  esac
done

# Check the arguments before creating anything, so a bad name leaves no branch.
[ -n "$VERSION_CODE" ] || [ "$MERGE_ONLY" -eq 1 ] || die "--version-code is required"
[ -n "$VERSION_NAME" ] || [ "$MERGE_ONLY" -eq 1 ] || die "--name is required"
if [ "$MERGE_ONLY" -eq 0 ]; then
  case "$VERSION_CODE" in
    ''|*[!0-9]*) die "--version-code must be a whole number, got '$VERSION_CODE'" ;;
  esac
  [ "$VERSION_CODE" -ge 34 ] || die "versionCode $VERSION_CODE is refused: 33 is the newest test app"
  case "$VERSION_NAME" in
    ''|*[!A-Za-z0-9._-]*) die "--name may hold only letters, digits, '.', '_' and '-'" ;;
  esac
  [ "${#VERSION_NAME}" -le 40 ] || die "--name is too long (40 characters at most)"
fi
[ "${#COMMITS[@]}" -gt 0 ] || die "give at least one commit"

# Live settings the app reads. The two above are the ones sharing depends on.
SETTINGS="SUPABASE_URL SUPABASE_PUBLISHABLE_KEY SHARING_URL SHARING_KEY GROCERY_CLOUD_BACKUP GROCERY_GMAIL_SIGN_IN GROCERY_PRIVACY_URL GROCERY_VOICE_URL GROCERY_STORES_URL GROCERY_FIREBASE_JSON"
missing=""
for s in $SETTINGS; do
  if [ "$s" = GROCERY_PRIVACY_URL ]; then
    [ -n "${!s:-}" ] || missing="$missing $s (built-in default)"
  else
    [ -n "${!s:-}" ] || missing="$missing $s"
  fi
done
printf 'settings from the environment:%s\n' "$missing"
printf 'warning: an app without SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY cannot share lists.\n'

# A settings file of yours would override the environment. Name it; the run goes ahead.
for p in "${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties" "$REPO_ROOT/local.properties"; do
  [ -f "$p" ] || continue
  for s in $SETTINGS; do
    if grep -qE "^[[:space:]]*${s}[[:space:]]*=" "$p"; then
      printf 'warning: %s is set in %s and wins over the environment.\n' "$s" "$p" >&2
    fi
  done
done

# Java 17 is the one this project compiles with.
if [ -z "${JAVA_HOME:-}" ]; then
  if [ "$(uname)" = Darwin ] && [ -x /usr/libexec/java_home ]; then
    JAVA_HOME="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
  fi
fi
[ -n "${JAVA_HOME:-}" ] || die "JAVA_HOME is not set. Set it to JDK 17, for example:
  JAVA_HOME=\$(/usr/libexec/java_home -v 17)"
"$JAVA_HOME/bin/java" -version 2>&1 | head -1 | grep -q '17\.' || die "JAVA_HOME is not JDK 17: $JAVA_HOME"

# The Android SDK. The project does not set it, so the machine needs it.
if [ -z "${ANDROID_HOME:-}" ] && [ -z "${ANDROID_SDK_ROOT:-}" ]; then
  for c in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    if [ -d "$c/platforms/android-36" ]; then ANDROID_HOME="$c"; break; fi
  done
fi
[ -n "${ANDROID_HOME:-}${ANDROID_SDK_ROOT:-}" ] || die "the Android SDK is not found. Set ANDROID_HOME."
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
[ -d "$ANDROID_HOME/platforms/android-36" ] || die "android-36 is not in $ANDROID_HOME"
AAPT2="$(find "$ANDROID_HOME" -name aapt2 -type f | head -1)"
[ -n "$AAPT2" ] || die "aapt2 is not in $ANDROID_HOME"
APKSIGNER=""
for bt in "$ANDROID_HOME"/build-tools/*; do
  [ -x "$bt/apksigner" ] && APKSIGNER="$bt/apksigner"
done

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BRANCH="a6/G-121-test-build"
WT="$REPO_ROOT/../grocery-a6-G-121"

# Wait for the other builds on the machine: at most two Gradle builds at once.
i=0
while :; do
  n="$(pgrep -fl GradleWrapperMain 2>/dev/null | grep -v pgrep | wc -l | tr -d ' ')"
  [ "$n" -eq 0 ] && break
  [ "$i" -ge 15 ] && die "another Gradle build is still running after 15 minutes; nothing was made"
  printf 'another Gradle build is running; waiting (%d)\n' "$n"
  sleep 20
  i=$((i + 1))
done

git -C "$REPO_ROOT" fetch -q --prune origin || die "git fetch origin failed"
HEAD="$(git -C "$REPO_ROOT" rev-parse origin/main)"
for c in "${COMMITS[@]}"; do
  git -C "$REPO_ROOT" rev-parse --verify --quiet "$c^{commit}" >/dev/null \
    || die "not a commit in this clone: $c"
done

BASE="$(mktemp -d "${TMPDIR:-/tmp}/a6-test-build.XXXXXX")"
cleanup() { rm -rf "$BASE"; }
trap cleanup EXIT

INIT="$BASE/version.gradle.init"
cat > "$INIT" <<'INIT_EOF'
// The version of a test app is passed in and never committed, and the release
// APK must stay unsigned. build.gradle belongs to another owner, so both come
// from here.
allprojects {
  afterEvaluate { project ->
    if (project.plugins.hasPlugin('com.android.application')) {
      project.android {
        variant.all { variant ->
          variant.outputs.all { output ->
            if (output.project.name == 'app') {
              output.versionCode = System.getenv('TEST_BUILD_VERSION_CODE').toInteger()
              output.versionName = System.getenv('TEST_BUILD_VERSION_NAME')
            }
            if (output.buildType == 'release') {
              output.signingConfig = null
            }
          }
        }
      }
    }
  }
}
INIT_EOF

export TEST_BUILD_VERSION_CODE="$VERSION_CODE"
export TEST_BUILD_VERSION_NAME="$VERSION_NAME"

# Remove a stale branch or worktree left by an earlier run of this script.
if git -C "$REPO_ROOT" show-ref --verify --quiet "refs/heads/$BRANCH"; then
  git -C "$REPO_ROOT" worktree remove --force "$WT" >/dev/null 2>&1 || true
  git -C "$REPO_ROOT" branch -D "$BRANCH" >/dev/null 2>&1 || true
fi
git -C "$REPO_ROOT" worktree add -q -b "$BRANCH" "$WT" "$HEAD" \
  || die "could not create the worktree; is $WT busy?"
echo "worktree: $WT  (branch $BRANCH, from $HEAD)"

# Merge in the order given. On a conflict, name the files and leave no merge.
KEEP=0
cleanup_all() {
  rm -rf "$BASE"
  if [ "$KEEP" -eq 0 ]; then
    git -C "$REPO_ROOT" worktree remove --force "$WT" >/dev/null 2>&1 || true
    git -C "$REPO_ROOT" branch -D "$BRANCH" >/dev/null 2>&1 || true
  fi
}
trap cleanup_all EXIT
trap 'exit 130' INT TERM

merged_files() { git -C "$WT" diff --name-only --diff-filter=U 2>/dev/null | grep -q .; }

merge_or_stop() {
  if git -C "$WT" merge --no-edit --no-ff "$1" >/dev/null 2>&1; then
    return 0
  fi
  printf 'test-build: these commits do not merge in this order. Nothing was changed.\n'
  printf 'conflicting files:\n'
  merged_files && git -C "$WT" diff --name-only --diff-filter=U | sed 's/^/  /'
  git -C "$WT" merge --abort >/dev/null 2>&1 || true
  exit 2
}

merge_or_stop "${COMMITS[0]}"
MERGED="$(git -C "$WT" log --format='%h %s' "$HEAD..HEAD")"
for c in "${COMMITS[@]:1}"; do
  printf 'merging %s\n' "$c"
  merge_or_stop "$c"
  MERGED="$MERGED
$(git -C "$WT" log --format='%h %s' -1 HEAD)"
done

if [ "$MERGE_ONLY" -eq 1 ]; then
  printf '\n===== merged (no build, by request)\n'
  KEEP=1
  printf 'main commit: %s\n' "$HEAD"
  printf 'commits merged:\n%s\n' "$MERGED" | sed 's/^/  /'
  printf 'branch and worktree stay so you can look: %s\n' "$WT"
  printf 'remove them with:\n  git -C %s worktree remove %s\n  git -C %s branch -D %s\n' \
    "$REPO_ROOT" "$WT" "$REPO_ROOT" "$BRANCH"
  exit 0
fi

TEST_DIR="$WT/Android/app/build/test-results/testDebugUnitTest"
summarise() {
  python3 - "$1" <<'PY_EOF'
import glob, sys, xml.etree.ElementTree as ET
d = sys.argv[1]
t = f = e = s = n = 0
files = glob.glob(d + "/*.xml")
if not files:
    print("   no test result files in %s" % d)
for p in files:
    r = ET.parse(p).getroot()
    n += 1
    t += int(r.get("tests", 0)); f += int(r.get("failures", 0))
    e += int(r.get("errors", 0)); s += int(r.get("skipped", 0))
print("   suites %d, tests %d, failed %d, errors %d, skipped %d" % (n, t, f, e, s))
PY_EOF
}

run_gradle() {
  ( cd "$WT/Android" && env -u SUPABASE_URL -u SUPABASE_PUBLISHABLE_KEY \
      JAVA_HOME="$JAVA_HOME" ANDROID_HOME="$ANDROID_HOME" \
      ./gradlew --no-daemon --console=plain "$@" )
}

# Test 1: without the conversation flag.
printf '\n== 1/3 testDebugUnitTest checkTour assembleDebug, no conversation flag\n'
run_gradle testDebugUnitTest checkTour assembleDebug \
  || die "the first test run failed; nothing is published. Reports stay in $WT"
printf 'results:\n'; summarise "$TEST_DIR"

# Test 2: with the conversation flag.
printf '\n== 2/3 testDebugUnitTest checkTour assembleDebug, -PGROCERY_CONVERSATION=true\n'
run_gradle -PGROCERY_CONVERSATION=true testDebugUnitTest checkTour assembleDebug \
  || die "the second test run failed; nothing is published. Reports stay in $WT"
printf 'results:\n'; summarise "$TEST_DIR"

# Test 3: the release app, unsigned, with the version that was passed in.
printf '\n== 3/3 release, unsigned, versionCode %s name %s\n' "$VERSION_CODE" "$VERSION_NAME"
APK="$WT/Android/app/build/outputs/apk/release/app-release-unsigned.apk"
run_gradle -PskipTourCheck=true assembleRelease \
  || die "the release build failed; nothing is published. The worktree stays at $WT"
[ -f "$APK" ] || die "no release APK at $APK"

# Prove the APK carries the version it was asked for, and that it is unsigned.
"$AAPT2" dump badging "$APK" 2>/dev/null | grep -E "^package: |^sdkVersion:" | sed 's/^/   /'
got_code="$("$AAPT2" dump badging "$APK" | sed -n 's/^package: .*versionCode=\([0-9]*\).*/\1/p')"
got_name="$("$AAPT2" dump badging "$APK" | sed -n 's/^package: .*versionName=.*'\''\(.*\)'\''.*/\1/p')"
[ "$got_code" = "$VERSION_CODE" ] || die "the APK is versionCode $got_code, not $VERSION_CODE"
[ "$got_name" = "$VERSION_NAME" ] || die "the APK is versionName '$got_name', not '$VERSION_NAME'"
if "$APKSIGNER" verify "$APK" >/dev/null 2>&1; then
  die "the release APK is signed; a test app must be unsigned"
fi
printf '   unsigned: yes\n'

if command -v shasum >/dev/null 2>&1; then SHA="$(shasum -a 256 "$APK" | cut -d' ' -f1)"
else SHA="$(sha256sum "$APK" | cut -d' ' -f1)"; fi

printf '\n===== done\n'
KEEP=1
printf 'main commit: %s\n' "$HEAD"
printf 'commits merged:\n%s\n' "$MERGED" | sed 's/^/  /'
printf 'test totals: the two runs above; this script stops at the first failure\n'
printf 'versionCode: %s\nversionName: %s\n' "$VERSION_CODE" "$VERSION_NAME"
printf 'APK: %s\n' "$APK"
printf 'SHA-256: %s\n' "$SHA"
printf 'branch and worktree stay so you can look: %s\n' "$WT"
printf 'remove them with:\n  git -C %s worktree remove %s\n  git -C %s branch -D %s\n' \
  "$REPO_ROOT" "$WT" "$REPO_ROOT" "$BRANCH"
