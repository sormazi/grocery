#!/usr/bin/env bash
# One commit in, one unsigned app out. The private file holds literal name=value lines.
# tools/test-build.sh <commit> <version-code> <version-name> <private-settings-file> <output.apk>
set -euo pipefail
umask 077
die() { echo "test-build: $1" >&2; exit 1; }
[ $# -eq 5 ] || die "usage: tools/test-build.sh <commit> <version-code> <version-name> <private-settings-file> <output.apk>"
root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel); cd "$root"
commit=$(git rev-parse --verify --quiet "$1^{commit}") || die "not a commit: $1"
code=$2; name=$3
case "$code" in ''|0*|*[!0-9]*) die "version code must be a positive whole number";; esac
case "$name" in ''|*[!A-Za-z0-9._-]*) die "version name may hold only letters, digits, '.', '_' and '-'";; esac
outside() {
  local dir path=$1
  [ ! -e "$path" ] || path=$(python3 -c 'import os,sys; print(os.path.realpath(sys.argv[1]))' "$path")
  dir=$(cd -P "$(dirname "$path")" 2>/dev/null && pwd) || die "folder not found for $2"
  if git -C "$dir" rev-parse --is-inside-work-tree >/dev/null 2>&1; then die "$2 must be outside the repository"; fi
  echo "$dir/$(basename "$path")"
}
[ -f "$4" ] || die "settings file not found"
settings=$(outside "$4" "settings file") || exit 1
out=$(outside "$5" "output") || exit 1
[ ! -e "$out" ] || die "output already exists: $out"
build=$(git show "$commit:Android/app/build.gradle") || die "could not read the build file"
case "$build" in *GROCERY_CONVERSATION*) ;; *) die "this commit cannot build with the new chat on";; esac
check=$(gh api "repos/{owner}/{repo}/commits/$commit/check-runs?check_name=android&filter=latest&per_page=100" \
  --jq '[.check_runs[]|select(.name=="android")]|sort_by(.id)|last|((.status // "missing") + " " + (.conclusion // ""))') || die "could not read GitHub checks"
[ "$check" = "completed success" ] || die "android check on GitHub is not green for $commit ($check)"
required="SUPABASE_URL SUPABASE_PUBLISHABLE_KEY GROCERY_CLOUD_BACKUP GROCERY_GMAIL_SIGN_IN GROCERY_PRIVACY_URL groceryVoiceUrl groceryStoresUrl groceryFirebaseJson"
sharing="GROCERY_SHARING_URL GROCERY_SHARING_KEY"
for k in $required $sharing; do unset "ORG_GRADLE_PROJECT_$k"; done
n=0
while IFS= read -r line || [ -n "$line" ]; do
  n=$((n+1)); case "$line" in ''|'#'*) continue;; *=*) ;; *) die "settings line $n is not name=value";; esac
  k=${line%%=*}; v=${line#*=}; var="ORG_GRADLE_PROJECT_$k"
  case " $required $sharing " in *" $k "*) ;; *) die "unknown setting on line $n";; esac
  [ -z "${!var+x}" ] || die "setting $k appears twice"
  export "$var=$v"
done < "$settings"
for k in $required; do var="ORG_GRADLE_PROJECT_$k"; [ -n "${!var:-}" ] || die "missing setting: $k"; done
for k in $sharing; do
  var="ORG_GRADLE_PROJECT_$k"
  if [ "${!var+x}" = x ] && [ -z "${!var}" ]; then die "empty setting: $k"; fi
done
url_set=${ORG_GRADLE_PROJECT_GROCERY_SHARING_URL+x}
key_set=${ORG_GRADLE_PROJECT_GROCERY_SHARING_KEY+x}
[ "$url_set" = "$key_set" ] || die "GROCERY_SHARING_URL and GROCERY_SHARING_KEY must be set together or omitted together"
[ -n "$url_set" ] || echo "test-build: purchase sharing settings are absent; building without purchase sharing"
case "$ORG_GRADLE_PROJECT_groceryFirebaseJson" in /*) ;; *) die "groceryFirebaseJson must be an absolute path";; esac
firebase=$(outside "$ORG_GRADLE_PROJECT_groceryFirebaseJson" "Firebase file") || exit 1
[ -f "$firebase" ] || die "groceryFirebaseJson does not name a file"
aapt2=$(ls "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"/build-tools/*/aapt2 2>/dev/null | tail -n 1 || true)
[ -n "$aapt2" ] || die "aapt2 not found; set ANDROID_HOME"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/grocery-test-build.XXXXXX")
wt="$(dirname "$root")/grocery-test-build-$(basename "$tmp")"
trap '[ ! -d "$wt" ] || git -C "$root" worktree remove --force "$wt" >/dev/null 2>&1 || true; rm -rf "$tmp"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
git worktree add -q --detach "$wt" "$commit"
cat > "$tmp/version.gradle" <<'EOF'
allprojects { p -> p.plugins.withId('com.android.application') {
  def c = p.extensions.getByName('androidComponents')
  c.finalizeDsl { a -> a.buildTypes.getByName('release').signingConfig = null }
  c.onVariants(c.selector().withBuildType('release')) { v -> v.outputs.each { o ->
    o.versionCode.set(System.getenv('TEST_BUILD_VERSION_CODE') as Integer)
    o.versionName.set(System.getenv('TEST_BUILD_VERSION_NAME'))
  } }
} }
EOF
while pgrep -f '[G]radleWrapperMain' >/dev/null; do sleep 10; done
(cd "$wt/Android" && TEST_BUILD_VERSION_CODE="$code" TEST_BUILD_VERSION_NAME="$name" \
  ./gradlew --no-daemon --console=plain --init-script "$tmp/version.gradle" -PGROCERY_CONVERSATION=true \
    -PGROCERY_SHARING_URL="${ORG_GRADLE_PROJECT_GROCERY_SHARING_URL:-}" \
    -PGROCERY_SHARING_KEY="${ORG_GRADLE_PROJECT_GROCERY_SHARING_KEY:-}" assembleRelease)
apk="$wt/Android/app/build/outputs/apk/release/app-release-unsigned.apk"
[ -f "$apk" ] || die "the build made no unsigned release app"
case "$("$aapt2" dump badging "$apk")" in *"versionCode='$code' versionName='$name'"*) ;; *) die "the app does not have the requested version";; esac
if "$(dirname "$aapt2")/apksigner" verify "$apk" >/dev/null 2>&1; then die "the app is signed"; fi
cp "$apk" "$out"
if command -v sha256sum >/dev/null 2>&1; then sum=$(sha256sum "$out"); else sum=$(shasum -a 256 "$out"); fi
echo "commit: $commit"
echo "version: $name ($code)"
echo "path: $out"
echo "sha256: ${sum%% *}"
