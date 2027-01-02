#!/usr/bin/env bash
# Download the android-all jars Robolectric 4.14.1 needs for SDK 34 and 35.
# Tests then read them from a local directory and do not use the network.
# SHA-256 values are Maven Central's own .jar.sha256 files.
set -euo pipefail

dest=${1:?usage: fetch-robolectric.sh <jar-directory>}
mkdir -p "$dest"

m2="${HOME}/.m2/repository/org/robolectric/android-all-instrumented"
# Robolectric 4.14.1 loads these for the SDKs this app tests.
# Format: version sha256
jars=(
  "14-robolectric-10818077-i7 3fdac2d463f431c6b8d83b9d0ca739e795de75fffedee648c6761bd4bd864701"
  "15-robolectric-12650502-i7 33c2d7cc4186d4605269d5d411fa1818972c5b30a9f70bfbbd3d430b076af52f"
)
bases=(
  "https://repo1.maven.org/maven2/org/robolectric/android-all-instrumented"
  "https://maven-central.storage-download.googleapis.com/maven2/org/robolectric/android-all-instrumented"
)

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

checksum_ok() {
  local file=$1 expected=$2
  [ -f "$file" ] && [ -s "$file" ] && [ "$(sha256_of "$file")" = "$expected" ]
}

place_jar() {
  local src=$1 flat=$2 name=$3
  rm -f "$flat"
  if ln "$src" "$flat" 2>/dev/null; then
    echo "linked $name from the local Maven cache"
  else
    cp "$src" "$flat"
    echo "copied $name from the local Maven cache"
  fi
}

fetch_one() {
  local version=$1 expected=$2
  local name="android-all-instrumented-${version}.jar"
  local cached="${m2}/${version}/${name}"
  local flat="${dest}/${name}"
  local attempt url tmp

  if [ -e "$flat" ] && ! checksum_ok "$flat" "$expected"; then
    echo "wrong checksum for $flat, deleting" >&2
    rm -f "$flat"
  fi

  if [ -e "$cached" ] && ! checksum_ok "$cached" "$expected"; then
    echo "wrong checksum for $cached, deleting" >&2
    rm -f "$cached"
  fi

  if checksum_ok "$cached" "$expected"; then
    if [ -e "$flat" ] && [ "$flat" -ef "$cached" ]; then
      echo "already have $name"
      return 0
    fi
    place_jar "$cached" "$flat" "$name"
    return 0
  fi

  if checksum_ok "$flat" "$expected"; then
    echo "already have $name"
    return 0
  fi

  mkdir -p "${m2}/${version}"
  tmp="${cached}.part"
  for attempt in 1 2 3 4 5; do
    for url in "${bases[@]}"; do
      echo "fetch $name attempt $attempt from $url"
      if curl -fsSL --retry 0 --connect-timeout 20 --max-time 180 \
          -o "$tmp" "${url}/${version}/${name}"; then
        if checksum_ok "$tmp" "$expected"; then
          mv "$tmp" "$cached"
          place_jar "$cached" "$flat" "$name"
          echo "saved $name"
          return 0
        fi
        echo "downloaded $name with the wrong checksum" >&2
      fi
      rm -f "$tmp"
    done
    echo "fetch $name failed on attempt $attempt" >&2
    sleep $((attempt * 2))
  done
  echo "could not fetch $name after 5 attempts" >&2
  return 1
}

for entry in "${jars[@]}"; do
  fetch_one ${entry}
done

for entry in "${jars[@]}"; do
  version=${entry%% *}
  expected=${entry##* }
  name="android-all-instrumented-${version}.jar"
  if ! checksum_ok "${dest}/${name}" "$expected"; then
    echo "missing or wrong ${dest}/${name}" >&2
    exit 1
  fi
done
